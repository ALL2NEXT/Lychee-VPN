package io.github.all2next.vpn.core.network.auth

import com.google.gson.annotations.SerializedName
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.time.Instant

internal open class BackendTokens(
    @SerializedName("tokenType") val tokenType: String? = null,
    @SerializedName("sessionId") val sessionId: String? = null,
    @SerializedName("accessToken") val accessToken: String? = null,
    @SerializedName("refreshToken") val refreshToken: String? = null,
    @SerializedName("accessExpiresAt") val accessExpiresAt: String? = null,
    @SerializedName("refreshExpiresAt") val refreshExpiresAt: String? = null,
    @SerializedName("absoluteExpiresAt") val absoluteExpiresAt: String? = null
)

internal data class SessionIdentity(val uid: String, val id: String, val backend: String)
internal class BackendSessionOwner(val uid: String, val sessionId: String? = null)

internal class SessionCredentials(
    val identity: SessionIdentity,
    val accessToken: String,
    val refreshToken: String,
    val accessExpiry: Long,
    val refreshExpiry: Long
)

internal class BackendSessions(
    private val storage: SessionStorage,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var current = load()
    private val identityState = MutableStateFlow(current?.identity)
    val identity = identityState.asStateFlow()

    @Synchronized
    fun install(backend: String, uid: String, tokens: BackendTokens) {
        val next = credentials(backend, uid, tokens)
        save(next)
    }

    @Synchronized
    fun clear(expected: SessionIdentity? = null) {
        if (expected == null || current?.identity == expected) {
            current = null
            identityState.value = null
            storage.write(null)
        }
    }

    @Synchronized
    fun access(
        backend: String,
        owner: BackendSessionOwner?,
        rejected: SessionCredentials? = null,
        rotate: (SessionCredentials) -> BackendTokens
    ): SessionCredentials {
        val session = current?.takeIf {
            it.identity.backend == backend &&
                (owner == null || (owner.uid == it.identity.uid &&
                    (owner.sessionId == null || owner.sessionId == it.identity.id)))
        } ?: throw IOException("session_required")
        if (rejected != null && rejected.identity != session.identity) throw IOException("session_changed")
        val now = clock()
        if (session.refreshExpiry <= now) {
            save(null)
            throw IOException("session_expired")
        }
        if (session.accessExpiry > now && (rejected == null || rejected.accessToken != session.accessToken)) return session

        // A process crash, cancellation or ambiguous transport error must never put the
        // old refresh token back on disk or make it available to a second request.
        storage.write(null)
        return try {
            val next = credentials(backend, session.identity.uid, rotate(session))
            if (next.identity != session.identity || next.refreshToken == session.refreshToken ||
                next.accessToken == session.accessToken) throw IOException("invalid_token_response")
            save(next)
            next
        } catch (error: Exception) {
            current = null
            identityState.value = null
            throw error
        }
    }

    private fun credentials(backend: String, uid: String, tokens: BackendTokens): SessionCredentials {
        val sessionId = tokens.sessionId
        val access = tokens.accessToken
        val refresh = tokens.refreshToken
        val accessExpiry = epochMillis(tokens.accessExpiresAt)
        val refreshExpiry = epochMillis(tokens.refreshExpiresAt)
        val absoluteExpiry = epochMillis(tokens.absoluteExpiresAt)
        if (uid.isBlank() || tokens.tokenType != "DPoP" || sessionId == null || !SESSION_ID.matches(sessionId) ||
            access == null || refresh == null || !TOKEN.matches(access) || !TOKEN.matches(refresh) || access == refresh ||
            accessExpiry <= 0 || refreshExpiry <= clock() || accessExpiry > absoluteExpiry || refreshExpiry > absoluteExpiry
        ) throw IOException("invalid_token_response")
        return SessionCredentials(SessionIdentity(uid, sessionId, backend), access, refresh, accessExpiry, refreshExpiry)
    }

    private fun save(credentials: SessionCredentials?) {
        val bytes = credentials?.let { value ->
            JsonObject().apply {
                addProperty("uid", value.identity.uid)
                addProperty("sessionId", value.identity.id)
                addProperty("backend", value.identity.backend)
                addProperty("accessToken", value.accessToken)
                addProperty("refreshToken", value.refreshToken)
                addProperty("accessExpiry", value.accessExpiry)
                addProperty("refreshExpiry", value.refreshExpiry)
            }.toString().toByteArray(Charsets.UTF_8)
        }
        try { storage.write(bytes) } finally { bytes?.fill(0) }
        current = credentials
        identityState.value = credentials?.identity
    }

    private fun load(): SessionCredentials? {
        return try {
            val bytes = storage.read() ?: return null
            val value = try { JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject }
            finally { bytes.fill(0) }
            val identity = SessionIdentity(value["uid"].asString, value["sessionId"].asString, value["backend"].asString)
            val access = value["accessToken"].asString
            val refresh = value["refreshToken"].asString
            val refreshExpiry = value["refreshExpiry"].asLong
            if (refreshExpiry <= clock() || !TOKEN.matches(access) || !TOKEN.matches(refresh)) {
                storage.write(null)
                null
            } else {
                SessionCredentials(identity, access, refresh, value["accessExpiry"].asLong, refreshExpiry)
            }
        } catch (_: Exception) {
            runCatching { storage.write(null) }
            null
        }
    }

    private fun epochMillis(value: String?): Long =
        value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrDefault(0) } ?: 0

    private companion object {
        val TOKEN = Regex("[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]")
        val SESSION_ID = Regex("[a-f0-9-]{36}")
    }
}
