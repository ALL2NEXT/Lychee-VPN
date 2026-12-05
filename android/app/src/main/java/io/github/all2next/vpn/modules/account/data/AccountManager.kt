package io.github.all2next.vpn.modules.account.data

import android.content.Context
import android.os.Build
import android.util.Patterns
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.network.auth.BackendSessionOwner
import io.github.all2next.vpn.core.network.auth.BackendSessions
import io.github.all2next.vpn.core.network.auth.EnrollmentProof
import io.github.all2next.vpn.core.network.auth.SessionIdentity
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountTrafficInfo
import io.github.all2next.vpn.modules.account.data.model.AccountActionRequest
import io.github.all2next.vpn.modules.account.data.model.AccountActionResponse
import io.github.all2next.vpn.modules.account.data.model.AccountDeviceProfile
import io.github.all2next.vpn.modules.account.data.model.ChallengeRequest
import io.github.all2next.vpn.modules.account.data.model.EnrollmentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import retrofit2.Response

internal class AccountManager(
    context: Context,
    private val sessions: BackendSessions = NetworkClient.accountSessions(context),
    private val onAccountPersisted: () -> Unit = {}
) : AccountAccess {
    private val accountPreferences = AccountPreferences(context.applicationContext)
    val sessionIdentity = sessions.identity
    val backendScopeChanges = NetworkClient.backendScopeChanges

    private val _accountInfo = MutableStateFlow(accountPreferences.loadPersistedAccount()?.takeIf(::ownsAccount))
    val accountInfo = _accountInfo.asStateFlow()
    override fun currentAccount(): AccountInfo? = _accountInfo.value?.takeIf(::ownsAccount)
    override fun isOfflineMode(): Boolean = accountPreferences.isOfflineMode()
    fun setOfflineMode(enabled: Boolean) = accountPreferences.setOfflineMode(enabled)
    override fun deviceId(): String = accountPreferences.deviceKey()

    fun onSessionStateChanged() {
        if (currentAccount() == null) _accountInfo.value = null
    }

    private fun ownsAccount(account: AccountInfo): Boolean =
        sessions.identity.value?.let { it.uid == account.uid && it.backend == NetworkClient.backendScope() } == true

    private fun api() = NetworkClient.service(AccountApi::class.java)
    private fun profile() = AccountDeviceProfile(
        BuildConfig.VERSION_NAME, Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(),
        Build.VERSION.RELEASE.orEmpty(), Build.VERSION.SDK_INT
    )

    private fun owner(identity: SessionIdentity) = BackendSessionOwner(identity.uid, identity.id)

    override suspend fun syncCurrentAccount(timeoutMs: Long): Result<AccountInfo> = authenticated(timeoutMs) { identity ->
        val account = api().sync(profile(), owner(identity)).checked("account_sync_failed").account
            ?: error("account_response_missing")
        persistAccount(account, identity)
    }

    suspend fun updateNickname(nickname: String, timeoutMs: Long): Result<AccountInfo> = authenticated(timeoutMs) { identity ->
        val name = nickname.trim()
        require(name.isNotBlank() && name.length <= 24) { "invalid_nickname" }
        val account = api().updateProfile(AccountActionRequest(nickname = name), owner(identity)).checked("nickname_update_failed").account
            ?: error("account_response_missing")
        persistAccount(account, identity)
    }

    suspend fun activateVipCard(code: String, timeoutMs: Long): Result<AccountInfo> = authenticated(timeoutMs) { identity ->
        val card = code.trim().uppercase().replace("-", "").replace(" ", "")
        require(card.matches(Regex("^VIP[A-HJ-NP-Z2-9]{12}$"))) { "invalid_vip_activation_request" }
        val account = api().activateVip(AccountActionRequest(code = card), owner(identity)).checked("vip_activation_failed").account
            ?: error("account_response_missing")
        persistAccount(account, identity)
    }

    suspend fun loginAccount(email: String, password: String, timeoutMs: Long): Result<AccountInfo> =
        enroll("login", email, password, null, null, timeoutMs)

    suspend fun registerAccount(
        email: String, password: String, registrationCode: String, emailCode: String, timeoutMs: Long
    ): Result<AccountInfo> = enroll("register", email, password,
        registrationCode.trim().uppercase().replace("-", "").replace(" ", ""), emailCode.trim(), timeoutMs)

    private suspend fun enroll(
        purpose: String, email: String, password: String, registrationCode: String?, emailCode: String?, timeoutMs: Long
    ): Result<AccountInfo> = remote(timeoutMs) {
        val normalizedEmail = normalizeEmail(email)
        require(password.isNotEmpty() && password.length <= 256) { "invalid_password" }
        val (backend, service) = NetworkClient.scopedService(AccountApi::class.java)
        val deviceId = deviceId()
        val challenge = service.challenge(ChallengeRequest(deviceId, normalizedEmail, purpose))
            .checked("challenge_failed").challenge ?: error("challenge_failed")
        val profile = profile()
        val enrolled = service.enroll(
            "api/account/$purpose",
            EnrollmentRequest(
                deviceId, normalizedEmail, password, challenge, profile.appVersion, profile.brand,
                profile.model, profile.androidVersion, profile.androidSdk, registrationCode, emailCode
            ),
            EnrollmentProof(challenge)
        ).checked("account_login_failed")
        val account = enrolled.account ?: error("account_response_missing")
        check(account.email.isNotBlank() && account.accountType in setOf("formal", "banned")) { "account_not_registered" }
        check(backend == NetworkClient.backendScope()) { "session_changed" }
        sessions.install(backend, account.uid, enrolled)
        persistAccount(account, sessions.identity.value ?: error("session_expired"))
    }

    suspend fun sendPublicEmailCode(email: String, reset: Boolean, timeoutMs: Long): Result<Unit> = remote(timeoutMs) {
        val purpose = if (reset) "reset" else "register"
        api().authAction("api/auth/email/send-code",
            AccountActionRequest(email = normalizeEmail(email), deviceId = deviceId(), purpose = purpose), null)
            .completed("email_code_failed")
    }

    suspend fun resetPassword(email: String, code: String, password: String, timeoutMs: Long): Result<Unit> = remote(timeoutMs) {
        api().authAction("api/auth/password/reset", AccountActionRequest(
            email = normalizeEmail(email), deviceId = deviceId(), code = code.trim(), newPassword = password
        ), null).completed("password_reset_failed")
    }

    suspend fun sendVerificationCode(timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        authAction("email/verification-code", identity)
    }

    suspend fun verifyEmail(code: String, timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        authAction("email/verify", identity, AccountActionRequest(code = code.trim()))
        if (sessions.identity.value == identity) currentAccount()?.let { persistAccount(it.copy(emailVerified = true), identity) }
    }

    suspend fun changePassword(current: String, replacement: String, timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        authAction("password/change", identity, AccountActionRequest(currentPassword = current, newPassword = replacement))
        clearLocalAccount(identity)
    }

    suspend fun listSessions(timeoutMs: Long) = authenticated(timeoutMs) { identity ->
        api().sessions(owner(identity)).checked("session_list_failed").sessions
    }

    suspend fun revokeSession(id: String, timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        api().revoke(id, owner(identity)).completed("session_revoke_failed")
        if (identity.id == id) clearLocalAccount(identity)
    }

    suspend fun logout(all: Boolean, timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        authAction(if (all) "logout-all" else "logout", identity)
        clearLocalAccount(identity)
    }

    suspend fun deleteAccount(password: String, timeoutMs: Long): Result<Unit> = authenticated(timeoutMs) { identity ->
        require(password.isNotEmpty() && password.length <= 256) { "invalid_account_password" }
        api().deleteAccount(AccountActionRequest(password = password), owner(identity)).completed("account_delete_failed")
        clearLocalAccount(identity)
    }

    private suspend fun authAction(path: String, identity: SessionIdentity, request: AccountActionRequest = AccountActionRequest()) {
        api().authAction("api/auth/$path", request, owner(identity)).completed("account_action_failed")
    }

    private suspend fun <T> authenticated(timeoutMs: Long, action: suspend (SessionIdentity) -> T): Result<T> = remote(timeoutMs) {
        val identity = sessions.identity.value?.takeIf { it.backend == NetworkClient.backendScope() }
            ?: error("session_required")
        action(identity)
    }

    private suspend fun <T> remote(timeoutMs: Long, action: suspend () -> T): Result<T> {
        if (isOfflineMode()) return Result.failure(IllegalStateException("offline_mode_enabled"))
        return try {
            Result.success(withContext(Dispatchers.IO) { withTimeout(timeoutMs.coerceIn(5000L, 60000L)) { action() } })
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("account_request_timeout"))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun <T> Response<T>.checked(fallback: String): T {
        if (!isSuccessful) {
            val code = errorBody()?.use { runCatching { JSONObject(it.string()).optString("error") }.getOrNull() }.orEmpty()
            throw IllegalStateException(code.ifBlank { fallback })
        }
        return body() ?: error(fallback)
    }

    private fun Response<AccountActionResponse>.completed(fallback: String) {
        val response = checked(fallback)
        check(response.ok) { response.error ?: fallback }
    }

    private fun normalizeEmail(email: String): String {
        val value = email.trim().lowercase()
        require(value.length <= 254 && Patterns.EMAIL_ADDRESS.matcher(value).matches()) { "invalid_email" }
        return value
    }

    private fun persistAccount(account: AccountInfo, identity: SessionIdentity): AccountInfo {
        check(account.uid == identity.uid && account.email.isNotBlank() && account.accountType in setOf("formal", "banned") &&
            sessions.identity.value == identity &&
            identity.backend == NetworkClient.backendScope()) { "session_changed" }
        val normalized = account.copy(accountType = if (account.deviceBlocked) "banned" else account.accountType)
        accountPreferences.storeAccount(normalized, normalized.traffic ?: AccountTrafficInfo())
        _accountInfo.value = normalized
        onAccountPersisted()
        return normalized
    }

    private fun clearLocalAccount(identity: SessionIdentity) {
        if (sessions.identity.value != identity) return
        sessions.clear(identity)
        accountPreferences.clearAccount()
        _accountInfo.value = null
    }
}
