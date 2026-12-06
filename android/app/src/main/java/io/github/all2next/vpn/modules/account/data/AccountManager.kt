package io.github.all2next.vpn.modules.account.data

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.network.auth.BackendAuthException
import io.github.all2next.vpn.core.network.auth.backendErrorCode
import io.github.all2next.vpn.core.network.auth.isTerminalAuthError
import io.github.all2next.vpn.core.network.security.SecurityReportRequestTag
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountDeviceQuota
import io.github.all2next.vpn.modules.account.api.AccountDevicesError
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountLoginChallenge
import io.github.all2next.vpn.modules.account.api.AccountTrafficInfo
import io.github.all2next.vpn.modules.account.data.model.AccountCredentialsRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDeviceRevokeRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDeleteRequest
import io.github.all2next.vpn.modules.account.data.model.AccountLoginResponse
import io.github.all2next.vpn.modules.account.data.model.AccountProfileUpdateRequest
import io.github.all2next.vpn.modules.account.data.model.AccountResponse
import io.github.all2next.vpn.modules.account.data.model.AccountSyncRequest
import io.github.all2next.vpn.modules.account.data.model.AccountVipActivationRequest
import io.github.all2next.vpn.modules.account.data.model.LoginDeviceSelectionRequest
import io.github.all2next.vpn.modules.account.data.model.SessionRefreshRequest
import io.github.all2next.vpn.modules.account.data.model.SessionTokens
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

internal class DeviceLoginLimitException(val challenge: AccountLoginChallenge) : IOException("device_limit_reached")

/** Shares the logged-in session between the activity and process-level tasks. */
internal class AccountManager(
    context: Context,
    storage: SessionStorage = SessionStore(context),
    private val api: () -> AccountApi = { NetworkClient.service(AccountApi::class.java) }
) : AccountAccess {
    private val accountPreferences = AccountPreferences(context)
    private val accountDevicesMutex = Mutex()
    private val accountDevicesLock = Any()
    private val loginMutex = Mutex()
    private val _accountDevices = MutableStateFlow(AccountDevicesState())
    private val _loginChallenge = MutableStateFlow<AccountLoginChallenge?>(null)
    private var lastAccountDevicesFetchAt = 0L
    private var accountDevicesGeneration = 0

    private val _accountInfo = MutableStateFlow(accountPreferences.loadPersistedAccount())
    private val sessions = SessionRepository(
        storage, _accountInfo.value?.uid, ::backendUrl, ::isOfflineMode,
        SystemClock::elapsedRealtime, refresh = ::refreshTokens
    )
    val sessionStatus = sessions.state
    val accountInfo = _accountInfo.asStateFlow()
    val accountDevices = _accountDevices.asStateFlow()
    val loginChallenge = _loginChallenge.asStateFlow()
    override fun requestSession(): BackendSessionRef? = sessionStatus.value.ref?.takeIf { it.backendUrl == backendUrl() }
    override fun currentAccount(): AccountInfo? = _accountInfo.value?.takeIf { it.uid == requestSession()?.uid }

    override fun isOfflineMode(): Boolean = accountPreferences.isOfflineMode()
    override fun deviceId(): String = accountPreferences.deviceKey()

    fun setOfflineMode(enabled: Boolean) {
        accountPreferences.setOfflineMode(enabled)
        if (enabled) clearAccountDevices()
    }

    override suspend fun syncCurrentAccount(timeoutMs: Long, session: BackendSessionRef?): Result<AccountInfo> =
        accountRequest(session, timeoutMs, "account_sync_failed") { ref ->
            api().syncAccount(ref, deviceProfile())
        }

    suspend fun refreshAccountDevices(
        timeoutMs: Long = 25_000L,
        force: Boolean = false,
        session: BackendSessionRef? = requestSession()
    ): Result<List<AccountDeviceInfo>> = accountDevicesMutex.withLock {
        if (session == null) return@withLock Result.failure(unavailableSession())
        val generation = synchronized(accountDevicesLock) {
            if (isOfflineMode() || session !== requestSession()) {
                return@withLock Result.failure(unavailableSession())
            }
            val cached = _accountDevices.value.takeIf { it.accountUid == session.uid } ?: AccountDevicesState()
            if (!force && cached.isLoaded && cached.error == null &&
                System.currentTimeMillis() - lastAccountDevicesFetchAt < DEVICE_LIST_OVERVIEW_REFRESH_COOLDOWN_MS
            ) return@withLock Result.success(cached.devices)

            _accountDevices.value = cached.copy(accountUid = session.uid, isLoading = true, error = null)
            accountDevicesGeneration
        }
        var responseStatus: Int? = null
        var failure: AccountDevicesError? = null
        try {
            val response = withTimeoutOrNull(timeoutMs.coerceIn(5_000L, 60_000L)) {
                api().getAccountDevices(session)
            } ?: throw SocketTimeoutException("account_devices_timeout")
            responseStatus = response.code()
            if (!response.isSuccessful) throw BackendAuthException(response.errorCode() ?: "account_devices_failed")
            val body = response.body()?.takeIf { it.ok }
            val devices = (body?.devices ?: throw BackendAuthException("invalid_account_devices_response"))
                .filterNotNull()
                .filter { it.id > 0L }
                .distinctBy { it.id }
                .sortedWith(compareByDescending<AccountDeviceInfo> { it.isCurrentDevice }
                    .thenByDescending { it.lastSeenAt }.thenByDescending { it.id })
            if (devices.none { it.isCurrentDevice }) throw BackendAuthException("current_device_missing")
            val quota = body?.quota ?: throw BackendAuthException("invalid_account_devices_response")
            sessions.withCurrent(session) {
                synchronized(accountDevicesLock) {
                    if (generation != accountDevicesGeneration) throw BackendAuthException("account_changed")
                    _accountDevices.value = AccountDevicesState(
                        accountUid = session.uid, devices = devices, quota = quota, isLoaded = true
                    )
                    lastAccountDevicesFetchAt = System.currentTimeMillis()
                }
            }
            Result.success(devices)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val category = classifyAccountDevicesError(error, responseStatus)
            failure = category
            if (error !is BackendAuthException || error.code !in setOf("account_changed", "offline_mode_enabled")) {
                Log.w(
                    "AccountManager",
                    "Device list load failed (category=${category.name}, status=$responseStatus, exception=${error.javaClass.simpleName})"
                )
            }
            Result.failure(error)
        } finally {
            synchronized(accountDevicesLock) {
                val state = _accountDevices.value
                if (generation == accountDevicesGeneration && state.isLoading) {
                    _accountDevices.value = state.copy(isLoading = false, error = failure)
                }
            }
        }
    }

    private fun classifyAccountDevicesError(error: Exception, status: Int?): AccountDevicesError = when (error) {
        is SocketTimeoutException -> AccountDevicesError.TIMEOUT
        is JsonParseException, is MalformedJsonException, is ClassCastException -> AccountDevicesError.INVALID_RESPONSE
        is SessionRefreshException -> when {
            error.reason == "account_banned" || error.reason == "device_banned" -> AccountDevicesError.ACCESS_DENIED
            error.terminal -> AccountDevicesError.SESSION_REQUIRED
            else -> AccountDevicesError.REQUEST_FAILED
        }
        is BackendAuthException -> when {
            error.code == "current_device_missing" -> AccountDevicesError.CURRENT_DEVICE_MISSING
            error.code == "invalid_account_devices_response" -> AccountDevicesError.INVALID_RESPONSE
            status == 403 || error.code == "account_banned" || error.code == "device_banned" -> AccountDevicesError.ACCESS_DENIED
            status == 401 || error.code in DEVICE_LIST_SESSION_ERRORS -> AccountDevicesError.SESSION_REQUIRED
            else -> AccountDevicesError.REQUEST_FAILED
        }
        is IOException -> AccountDevicesError.NETWORK
        else -> AccountDevicesError.REQUEST_FAILED
    }

    fun clearAccountDevices() = synchronized(accountDevicesLock) {
        accountDevicesGeneration += 1
        _accountDevices.value = AccountDevicesState()
        lastAccountDevicesFetchAt = 0L
    }

    suspend fun revokeAccountDevice(
        deviceRowId: Long,
        timeoutMs: Long = 15_000L,
        session: BackendSessionRef? = requestSession()
    ): Result<Unit> = revokeDeviceSessions(timeoutMs, session) { ref ->
        api().revokeAccountDevice(ref, AccountDeviceRevokeRequest(deviceRowId))
    }

    suspend fun revokeOtherAccountDevices(
        timeoutMs: Long = 15_000L,
        session: BackendSessionRef? = requestSession()
    ): Result<Unit> = revokeDeviceSessions(timeoutMs, session) { ref ->
        api().revokeOtherAccountDevices(ref)
    }

    private suspend fun revokeDeviceSessions(
        timeoutMs: Long,
        session: BackendSessionRef?,
        request: suspend (BackendSessionRef) -> Response<io.github.all2next.vpn.modules.account.data.model.AccountActionResponse>
    ): Result<Unit> {
        if (session == null) return Result.failure(unavailableSession())
        synchronized(accountDevicesLock) {
            _accountDevices.value = _accountDevices.value.copy(isMutating = true)
        }
        return try {
            runCatching {
                val response = withTimeout(timeoutMs.coerceIn(5_000L, 30_000L)) { request(session) }
                    .readBody("account_device_revoke_failed")
                if (!response.ok) throw BackendAuthException("account_device_revoke_failed")
                refreshAccountDevices(timeoutMs = timeoutMs, force = true, session = session)
                Unit
            }
        } finally {
            synchronized(accountDevicesLock) {
                _accountDevices.value = _accountDevices.value.copy(isMutating = false)
            }
        }
    }

    private fun deviceProfile() = AccountSyncRequest(
        BuildConfig.VERSION_NAME, Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(),
        Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT
    )

    suspend fun activateVipCard(code: String, timeoutMs: Long = 10_000L): Result<AccountInfo> {
        val normalized = code.trim().uppercase().replace("-", "").replace(" ", "")
        if (!normalized.matches(Regex("^VIP[A-HJ-NP-Z2-9]{12}$"))) {
            return Result.failure(IllegalArgumentException("invalid_vip_activation_request"))
        }
        return accountRequest(requestSession(), timeoutMs, "vip_activation_failed") { ref ->
            api().activateVip(ref, AccountVipActivationRequest(normalized))
        }
    }

    suspend fun updateNickname(nickname: String, timeoutMs: Long = 10_000L): Result<AccountInfo> {
        val normalized = nickname.trim()
        if (normalized.isBlank() || normalized.length > 24) {
            return Result.failure(IllegalArgumentException("invalid_nickname"))
        }
        return accountRequest(requestSession(), timeoutMs, "account_profile_failed") { ref ->
            api().updateAccountProfile(ref, AccountProfileUpdateRequest(normalized))
        }
    }

    private suspend fun accountRequest(
        ref: BackendSessionRef?,
        timeoutMs: Long,
        errorCode: String,
        request: suspend (BackendSessionRef) -> Response<AccountResponse>
    ): Result<AccountInfo> {
        if (isOfflineMode() || ref == null) return Result.failure(unavailableSession())
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5_000L, 60_000L)) { request(ref) }.readBody(errorCode)
            val account = response.account?.takeIf { response.ok && it.uid == ref.uid }
                ?: throw BackendAuthException(errorCode)
            sessions.withCurrent(ref) { persistAccount(account) }
            account
        }
    }

    suspend fun loginAccount(email: String, password: String, timeoutMs: Long = 10_000L): Result<AccountInfo> =
        issueSession(email, password, registrationCode = null, timeoutMs)

    suspend fun registerAccount(
        email: String, password: String, registrationCode: String = "", timeoutMs: Long = 10_000L
    ): Result<AccountInfo> = issueSession(
        email, password, registrationCode.trim().uppercase().replace("-", "").replace(" ", ""), timeoutMs
    )

    suspend fun completeLoginDeviceSelection(
        challengeToken: String,
        selectedDeviceRowIds: List<Long>,
        timeoutMs: Long = 15_000L
    ): Result<AccountInfo> = loginMutex.withLock {
        val challenge = _loginChallenge.value
        if (challenge == null || challenge.challengeToken != challengeToken) {
            return@withLock Result.failure(BackendAuthException("login_challenge_expired"))
        }
        if (selectedDeviceRowIds.size > 10_000 || selectedDeviceRowIds.any { it < 1L } ||
            selectedDeviceRowIds.toSet().size != selectedDeviceRowIds.size
        ) return@withLock Result.failure(BackendAuthException("invalid_login_challenge_request"))
        if (isOfflineMode()) return@withLock Result.failure(unavailableSession())
        val backend = backendUrl()
        val profile = deviceProfile()
        val request = LoginDeviceSelectionRequest(
            challengeToken, selectedDeviceRowIds, profile.appVersion, profile.brand,
            profile.model, profile.androidVersion, profile.androidSdk
        )
        runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5_000L, 30_000L)) {
                api().completeLoginChallenge(backend + "/api/account/login/complete", request)
            }
            if (!response.isSuccessful) throw loginResponseFailure(response, "account_login_failed")
            val payload = response.body()?.takeIf { it.ok }
                ?: throw BackendAuthException("account_login_failed")
            val account = payload.account?.takeIf { it.uid.isNotBlank() }
                ?: throw BackendAuthException("account_login_failed")
            val tokens = payload.session ?: throw BackendAuthException("invalid_session_response")
            withContext(Dispatchers.IO) {
                sessions.install(backend, account.uid, tokens) {
                    _loginChallenge.value = null
                    clearAccountDevices()
                    persistAccount(account)
                }
            }
            account
        }
    }

    fun clearLoginDeviceChallenge() {
        _loginChallenge.value = null
    }

    private suspend fun issueSession(
        email: String, password: String, registrationCode: String?, timeoutMs: Long
    ): Result<AccountInfo> = loginMutex.withLock {
        if (isOfflineMode()) return@withLock Result.failure(unavailableSession())
        if (registrationCode == null) _loginChallenge.value = null
        val normalizedEmail = email.trim().lowercase()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
            return@withLock Result.failure(IllegalArgumentException("invalid_email"))
        }
        if (password.length !in 8..128) return@withLock Result.failure(IllegalArgumentException("invalid_password"))
        val backend = backendUrl()
        val endpoint = if (registrationCode == null) "/api/account/login" else "/api/account/register"
        val errorCode = if (registrationCode == null) "account_login_failed" else "account_registration_failed"
        val profile = deviceProfile()
        val request = AccountCredentialsRequest(
            deviceId(), normalizedEmail, password, profile.appVersion, profile.brand,
            profile.model, profile.androidVersion, profile.androidSdk, registrationCode
        )
        runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5_000L, 30_000L)) {
                api().issueSession(backend + endpoint, request)
            }
            if (!response.isSuccessful) throw loginResponseFailure(response, errorCode)
            val payload = response.body()?.takeIf { it.ok }
                ?: throw BackendAuthException(errorCode)
            val account = payload.account?.takeIf { it.uid.isNotBlank() }
                ?: throw BackendAuthException(errorCode)
            val tokens = payload.session ?: throw BackendAuthException("invalid_session_response")
            withContext(Dispatchers.IO) {
                sessions.install(backend, account.uid, tokens) {
                    _loginChallenge.value = null
                    clearAccountDevices()
                    persistAccount(account)
                }
            }
            account
        }
    }

    private fun loginResponseFailure(response: Response<AccountLoginResponse>, fallback: String): IOException {
        val raw = response.errorBody()?.use { it.string() }.orEmpty()
        val code = backendErrorCode(raw) ?: fallback
        if (code == "device_limit_reached") {
            val payload = runCatching { Gson().fromJson(raw, AccountLoginResponse::class.java) }.getOrNull()
            val token = payload?.challengeToken?.takeIf { it.matches(Regex("^[A-Za-z0-9_-]{43}$")) }
            val expiresAt = payload?.expiresAt?.takeIf { it.isNotBlank() }
            val quota = payload?.quota
            val devices = payload?.devices?.filterNotNull()?.filter { it.id > 0L }
            if (token != null && expiresAt != null && quota != null && devices != null) {
                val challenge = AccountLoginChallenge(token, expiresAt, quota, devices)
                _loginChallenge.value = challenge
                return DeviceLoginLimitException(challenge)
            }
            return BackendAuthException("invalid_login_challenge_response")
        }
        if (code == "login_challenge_expired") _loginChallenge.value = null
        return BackendAuthException(code)
    }

    private fun refreshTokens(ref: BackendSessionRef, refreshToken: String): SessionTokens {
        val request = api().refreshSession(ref.backendUrl + "/api/account/refresh",
            SessionRefreshRequest(refreshToken), SecurityReportRequestTag)
        // A blocking call here does not take a slot from OkHttp's asynchronous request dispatcher.
        request.timeout().timeout(15L, TimeUnit.SECONDS)
        val response = request.execute()
        if (!response.isSuccessful) {
            val code = response.errorCode()
            throw SessionRefreshException(code ?: "session_refresh_failed", isTerminalAuthError(response.code(), code))
        }
        return response.body()?.takeIf { it.ok }?.session ?: throw BackendAuthException("invalid_session_response")
    }

    suspend fun logout(timeoutMs: Long, ref: BackendSessionRef? = requestSession()): Result<Unit> = loginMutex.withLock {
        if (ref == null || ref !== requestSession()) return@withLock Result.failure(unavailableSession())
        val result = runCatching {
            if (isOfflineMode()) throw unavailableSession()
            val response = withTimeout(timeoutMs.coerceIn(5_000L, 30_000L)) { api().logout(ref) }
            if (!response.readBody("account_logout_failed").ok) throw BackendAuthException("account_logout_failed")
        }
        if (result.isSuccess || (requestSession() == null && sessionStatus.value.loginReason in TERMINAL_LOGIN_REASONS)) {
            withContext(Dispatchers.IO) { clearLocalAccount(ref) }
            Result.success(Unit)
        } else {
            result
        }
    }

    suspend fun deleteAccount(
        password: String, timeoutMs: Long = 10_000L, ref: BackendSessionRef? = requestSession()
    ): Result<Unit> = loginMutex.withLock {
        if (ref == null || ref !== requestSession()) return@withLock Result.failure(unavailableSession())
        if (isOfflineMode()) return@withLock Result.failure(unavailableSession())
        if (password.length !in 8..128) {
            return@withLock Result.failure(IllegalArgumentException("invalid_account_password"))
        }
        runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5_000L, 30_000L)) {
                api().deleteAccount(ref, AccountDeleteRequest(password))
            }
            if (!response.readBody("account_delete_failed").ok) throw BackendAuthException("account_delete_failed")
            withContext(Dispatchers.IO) { clearLocalAccount(ref) }
        }
    }

    suspend fun registrationSettings(timeoutMs: Long) = withTimeout(timeoutMs.coerceIn(3_000L, 15_000L)) {
        api().registrationSettings()
    }

    private fun unavailableSession() = BackendAuthException(
        if (isOfflineMode()) "offline_mode_enabled" else sessionStatus.value.loginReason ?: "access_token_required"
    )

    private fun <T> Response<T>.readBody(fallback: String): T {
        if (!isSuccessful) throw BackendAuthException(errorCode() ?: fallback)
        return body() ?: throw BackendAuthException(fallback)
    }

    private fun Response<*>.errorCode(): String? = errorBody()?.use { backendErrorCode(it.string()) }

    private fun persistAccount(account: AccountInfo) {
        require(account.email.isNotBlank() && account.accountType in setOf("formal", "banned")) { "account_not_registered" }
        val normalized = account.copy(accountType = if (account.deviceBlocked) "banned" else account.accountType)
        if (_accountInfo.value?.uid != normalized.uid) clearAccountDevices()
        accountPreferences.storeAccount(normalized, normalized.traffic ?: AccountTrafficInfo())
        _accountInfo.value = normalized
    }

    private fun clearLocalAccount(ref: BackendSessionRef) {
        sessions.clear(ref)
        accountPreferences.clearAccount()
        _accountInfo.value = null
        _loginChallenge.value = null
        clearAccountDevices()
    }

    companion object {
        private const val DEVICE_LIST_OVERVIEW_REFRESH_COOLDOWN_MS = 60_000L
        private val DEVICE_LIST_SESSION_ERRORS = setOf(
            "access_token_required", "invalid_access_token", "access_token_expired", "account_changed", "backend_changed",
            "session_login_required", "session_storage_unavailable"
        )
        private val TERMINAL_LOGIN_REASONS = setOf(
            "invalid_refresh_token", "refresh_token_expired", "session_expired", "session_revoked", "account_banned", "device_banned"
        )
        @Volatile private var instance: AccountManager? = null

        fun get(context: Context): AccountManager = instance ?: synchronized(this) {
            instance ?: AccountManager(context.applicationContext).also {
                NetworkClient.installSessions(it.sessions)
                instance = it
            }
        }

        private fun backendUrl() = AppConfig.BACKEND_URL.trimEnd('/')
    }
}
