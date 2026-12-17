package io.github.all2next.vpn.modules.account.data

import io.github.all2next.vpn.core.network.auth.BackendAuthException
import io.github.all2next.vpn.core.network.auth.BackendSessionAccess
import io.github.all2next.vpn.modules.account.data.model.SessionTokens
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

internal class SessionRefreshException(val reason: String, val terminal: Boolean) : IOException(reason)

internal data class LocalSessionState(val ref: BackendSessionRef? = null, val loginReason: String? = null)

internal class SessionRepository(
    private val storage: SessionStorage,
    persistedUid: String?,
    private val backend: () -> String,
    private val offline: () -> Boolean,
    private val elapsedTime: () -> Long,
    private val wallTime: () -> Long = System::currentTimeMillis,
    private val onInvalidated: () -> Unit = {},
    private val refresh: (BackendSessionRef, String) -> SessionTokens
) : BackendSessionAccess {
    private class ActiveSession(
        val ref: BackendSessionRef,
        val stored: StoredSession,
        val accessToken: String? = null,
        val accessDeadline: Long = 0
    )

    private class RefreshFlight(val session: ActiveSession) {
        val result = CompletableFuture<String>()
    }

    private val lock = Any()
    private var active: ActiveSession? = null
    private var refreshing: RefreshFlight? = null
    private val _state = MutableStateFlow(LocalSessionState())
    val state = _state.asStateFlow()

    init {
        try {
            val saved = storage.read()
            if (saved != null) {
                val reason = when {
                    saved.backendUrl != backend() || saved.uid != persistedUid -> "session_login_required"
                    else -> storedError(saved)
                }
                if (reason == null) {
                    val ref = BackendSessionRef(saved.backendUrl, saved.uid)
                    active = ActiveSession(ref, saved)
                    _state.value = LocalSessionState(ref)
                } else {
                    clearLocked(reason)
                }
            } else if (persistedUid != null) {
                _state.value = LocalSessionState(loginReason = "session_login_required")
            }
        } catch (_: Exception) {
            clearLocked("session_storage_unavailable")
        }
    }

    fun install(backendUrl: String, uid: String, tokens: SessionTokens, saveAccount: () -> Unit) = synchronized(lock) {
        if (backendUrl != backend()) throw BackendAuthException("backend_changed")
        val ref = BackendSessionRef(backendUrl, uid)
        val credentials = parseCredentials(ref, tokens)
        saveLocked(credentials.stored)
        try {
            saveAccount()
        } catch (error: Exception) {
            clearLocked("session_storage_unavailable")
            throw error
        }
        active = credentials
        _state.value = LocalSessionState(ref)
    }

    fun <T> withCurrent(session: BackendSessionRef, action: () -> T): T = synchronized(lock) {
        requireCurrentLocked(session)
        action()
    }

    override fun checkCurrent(session: BackendSessionRef) {
        synchronized(lock) { requireCurrentLocked(session) }
    }

    override fun invalidate(session: BackendSessionRef, reason: String) = synchronized(lock) {
        if (active?.ref === session) clearLocked(reason)
    }

    fun clear(session: BackendSessionRef) = synchronized(lock) {
        if (active?.ref === session) clearLocked(null)
    }

    override fun backendChanged() = synchronized(lock) {
        if (active?.ref?.backendUrl?.let { it != backend() } == true) clearLocked("backend_changed")
    }

    override fun accessToken(session: BackendSessionRef, rejectedToken: String?): String {
        val (flight, owner) = synchronized(lock) {
            val current = requireCurrentLocked(session)
            storedError(current.stored)?.let { reason ->
                clearLocked(reason)
                throw BackendAuthException(reason)
            }
            val previous = refreshing?.takeIf { it.session.ref === session }
            if (previous != null) {
                previous to false
            } else {
                val token = current.accessToken
                if (token != null && token != rejectedToken && current.accessDeadline > elapsedTime()) return token
                RefreshFlight(current).also { refreshing = it } to true
            }
        }
        if (owner) refreshOnce(flight)
        val token = try {
            flight.result.get()
        } catch (error: ExecutionException) {
            throw (error.cause as? IOException ?: BackendAuthException("session_refresh_failed"))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw BackendAuthException("session_refresh_interrupted")
        }
        checkCurrent(session)
        return token
    }

    private fun refreshOnce(flight: RefreshFlight) {
        val session = flight.session.ref
        try {
            val tokens = refresh(session, flight.session.stored.refreshToken)
            synchronized(lock) {
                // Persist a rotation already confirmed by the server, even if the app just went offline.
                requireCurrentLocked(session, requireOnline = false)
                val credentials = parseCredentials(session, tokens)
                saveLocked(credentials.stored)
                active = credentials
                flight.result.complete(checkNotNull(credentials.accessToken))
            }
        } catch (error: Exception) {
            if (error is SessionRefreshException && error.terminal) invalidate(session, error.reason)
            flight.result.completeExceptionally(error)
        } finally {
            synchronized(lock) { if (refreshing === flight) refreshing = null }
        }
    }

    private fun requireCurrentLocked(session: BackendSessionRef, requireOnline: Boolean = true): ActiveSession {
        if (requireOnline && offline()) throw BackendAuthException("offline_mode_enabled")
        val current = active
        if (current?.ref !== session || session.backendUrl != backend()) throw BackendAuthException("account_changed")
        return current
    }

    private fun parseCredentials(ref: BackendSessionRef, tokens: SessionTokens): ActiveSession {
        val access = tokens.accessToken?.takeIf(OPAQUE_TOKEN::matches)
        val refresh = tokens.refreshToken?.takeIf(OPAQUE_TOKEN::matches)
        val refreshExpiry = timestamp(tokens.refreshExpiresAt)
        val absoluteExpiry = timestamp(tokens.absoluteExpiresAt)
        if (tokens.tokenType != "Bearer" || access == null || refresh == null || access == refresh ||
            tokens.expiresIn !in 1..MAX_ACCESS_LIFETIME_SECONDS || refreshExpiry == null || absoluteExpiry == null
        ) throw BackendAuthException("invalid_session_response")

        val stored = StoredSession(ref.backendUrl, ref.uid, refresh, refreshExpiry, absoluteExpiry)
        storedError(stored)?.let { throw BackendAuthException(it) }
        val lifetime = tokens.expiresIn * 1000L
        return ActiveSession(ref, stored, access, elapsedTime() + lifetime - minOf(lifetime / 2, REFRESH_EARLY_MS))
    }

    private fun timestamp(value: String?): Long? = value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun storedError(session: StoredSession): String? = when {
        !OPAQUE_TOKEN.matches(session.refreshToken) || session.refreshExpiresAt > session.absoluteExpiresAt -> "session_login_required"
        session.absoluteExpiresAt <= wallTime() -> "session_expired"
        session.refreshExpiresAt <= wallTime() -> "refresh_token_expired"
        else -> null
    }

    private fun saveLocked(session: StoredSession) {
        try {
            storage.write(session)
        } catch (_: Exception) {
            clearLocked("session_storage_unavailable")
            throw BackendAuthException("session_storage_unavailable")
        }
    }

    private fun clearLocked(reason: String?) {
        val cleared = runCatching { storage.clear() }.isSuccess
        active = null
        if (reason != null) runCatching { onInvalidated() }
        _state.value = LocalSessionState(loginReason = if (cleared) reason else "session_storage_unavailable")
    }

    private companion object {
        val OPAQUE_TOKEN = Regex("[A-Za-z0-9_-]{43}")
        const val MAX_ACCESS_LIFETIME_SECONDS = 900L
        const val REFRESH_EARLY_MS = 30_000L
    }
}
