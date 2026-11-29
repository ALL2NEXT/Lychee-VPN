package io.github.HanJason233.chimera.feature.account.data

import android.content.Context
import android.os.Build
import io.github.HanJason233.chimera.BuildConfig
import io.github.HanJason233.chimera.core.network.NetworkClient
import io.github.HanJason233.chimera.core.network.security.SecurityReportRequestTag
import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.feature.account.data.model.AccountActionResponse
import io.github.HanJason233.chimera.feature.account.data.model.AccountDeleteRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountInfo
import io.github.HanJason233.chimera.feature.account.data.model.AccountLoginRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountProfileUpdateRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountRegisterRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountRegisterResponse
import io.github.HanJason233.chimera.feature.account.data.model.AccountTrafficInfo
import io.github.HanJason233.chimera.feature.account.data.model.AccountVipActivationRequest
import io.github.HanJason233.chimera.feature.account.data.model.SecurityFindingReportRequest
import io.github.HanJason233.chimera.feature.account.data.model.TrafficReportRequest
import io.github.HanJason233.chimera.feature.account.data.model.TrafficReportResponse
import io.github.HanJason233.chimera.feature.notification.data.ClientNotificationFeed
import io.github.HanJason233.chimera.feature.notification.data.NotificationApi
import io.github.HanJason233.chimera.security.handling.NativeSecurityActions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import retrofit2.Response

/** Keeps the current registered account and device identity. */
class AccountManager(private val context: Context) {
    private val accountPreferences = AccountPreferences(context)

    private val _accountInfo = MutableStateFlow(accountPreferences.loadPersistedAccount())
    val accountInfo = _accountInfo.asStateFlow()
    fun currentAccount(): AccountInfo? = _accountInfo.value

    fun isOfflineMode(): Boolean = accountPreferences.isOfflineMode()

    fun setOfflineMode(enabled: Boolean) = accountPreferences.setOfflineMode(enabled)

    fun accountId(): String = accountPreferences.deviceKey()

    suspend fun syncCurrentAccount(timeoutMs: Long = 25000L): Result<AccountInfo> {
        if (isOfflineMode()) return Result.failure(IllegalStateException("offline_mode_enabled"))
        if (currentAccount() == null) return Result.failure(IllegalStateException("account_not_synced"))
        if (AppConfig.BACKEND_URL.isBlank()) return Result.failure(IllegalStateException("backend_url_missing"))
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 60000L)) {
                NetworkClient.service(AccountApi::class.java).registerAccount(
                    accountEndpoint("/api/account/sync"),
                    accountRequest()
                )
            }
            readAccountResponse(response, "account_sync_failed").also(::persistAccount)
        }
    }

    private fun accountRequest(
        email: String? = null,
        password: String? = null,
        registrationCode: String? = null
    ) = AccountRegisterRequest(
        deviceId = accountId(),
        appVersion = BuildConfig.VERSION_NAME,
        brand = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        androidVersion = Build.VERSION.RELEASE.orEmpty(),
        androidSdk = Build.VERSION.SDK_INT,
        email = email,
        password = password,
        registrationCode = registrationCode
    )

    private fun readAccountResponse(response: Response<AccountRegisterResponse>, fallback: String): AccountInfo {
        if (!response.isSuccessful) {
            val errorBody = response.errorBody()?.string().orEmpty()
            val errorCode = runCatching { JSONObject(errorBody).optString("error") }.getOrDefault("")
            throw IllegalStateException(errorCode.ifBlank { fallback })
        }
        return response.body()?.account ?: throw IllegalStateException(fallback)
    }

    suspend fun getClientNotifications(timeoutMs: Long = 10000L): Result<ClientNotificationFeed> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).getClientNotifications(
                    accountEndpoint("/api/client/notifications"),
                    accountId()
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notifications_read_failed")
            }
            response
        }
    }

    suspend fun markClientNotificationRead(
        notificationId: Long,
        timeoutMs: Long = 10000L
    ): Result<Unit> = notificationAction(
        path = "/api/client/notifications/$notificationId/read",
        timeoutMs = timeoutMs
    )

    suspend fun markAllClientNotificationsRead(timeoutMs: Long = 10000L): Result<Unit> =
        notificationAction(
            path = "/api/client/notifications/read-all",
            timeoutMs = timeoutMs
        )

    private suspend fun notificationAction(path: String, timeoutMs: Long): Result<Unit> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).markClientNotificationRead(
                    accountEndpoint(path),
                    accountId()
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notification_mark_read_failed")
            }
        }
    }

    suspend fun activateVipCard(code: String, timeoutMs: Long = 10000L): Result<AccountInfo> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        val normalizedCode = code.trim().uppercase().replace("-", "").replace(" ", "")
        if (!normalizedCode.matches(Regex("^VIP[A-HJ-NP-Z2-9]{12}$"))) {
            return Result.failure(IllegalArgumentException("invalid_vip_activation_request"))
        }
        if (currentAccount()?.accountType == "banned") {
            return Result.failure(IllegalStateException("account_banned"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).activateVip(
                    accountEndpoint("/api/account/activate-vip"),
                    AccountVipActivationRequest(accountId(), normalizedCode)
                )
            }
            if (!response.isSuccessful) {
                val errorBody = response.errorBody()?.string().orEmpty()
                val errorCode = runCatching { JSONObject(errorBody).optString("error") }.getOrDefault("")
                throw IllegalStateException(errorCode.ifBlank { "vip_activation_failed" })
            }
            val account = response.body()?.account ?: throw IllegalStateException("account_response_missing")
            persistAccount(account)
            account
        }
    }

    suspend fun updateNickname(nickname: String, timeoutMs: Long = 10000L): Result<AccountInfo> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        val normalizedNickname = nickname.trim()
        if (normalizedNickname.isBlank() || normalizedNickname.length > 24) {
            return Result.failure(IllegalArgumentException("invalid_nickname"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).updateAccountProfile(
                    accountEndpoint("/api/account/profile"),
                    AccountProfileUpdateRequest(accountId(), normalizedNickname)
                )
            }
            val account = response.account ?: throw IllegalStateException(
                response.error ?: "account_response_missing"
            )
            persistAccount(account)
            account
        }
    }

    suspend fun loginAccount(
        email: String,
        password: String,
        timeoutMs: Long = 10000L
    ): Result<AccountInfo> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        val normalizedEmail = email.trim().lowercase()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
            return Result.failure(IllegalArgumentException("invalid_email"))
        }
        if (password.length !in 8..128) {
            return Result.failure(IllegalArgumentException("invalid_password"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).loginAccount(
                    accountEndpoint("/api/account/login"),
                    AccountLoginRequest(
                        deviceId = accountId(),
                        email = normalizedEmail,
                        password = password,
                        appVersion = BuildConfig.VERSION_NAME,
                        brand = Build.MANUFACTURER.orEmpty(),
                        model = Build.MODEL.orEmpty(),
                        androidVersion = Build.VERSION.RELEASE.orEmpty(),
                        androidSdk = Build.VERSION.SDK_INT
                    )
                )
            }
            readAccountResponse(response, "account_login_failed").also(::persistAccount)
        }
    }

    suspend fun registerAccount(
        email: String,
        password: String,
        registrationCode: String = "",
        timeoutMs: Long = 10000L
    ): Result<AccountInfo> {
        if (isOfflineMode()) return Result.failure(IllegalStateException("offline_mode_enabled"))
        val normalizedEmail = email.trim().lowercase()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()) {
            return Result.failure(IllegalArgumentException("invalid_email"))
        }
        if (password.length !in 8..128) {
            return Result.failure(IllegalArgumentException("invalid_password"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).registerAccount(
                    accountEndpoint("/api/account/register"),
                    accountRequest(
                        normalizedEmail,
                        password,
                        registrationCode.trim().uppercase().replace("-", "").replace(" ", "")
                    )
                )
            }
            readAccountResponse(response, "account_registration_failed").also(::persistAccount)
        }
    }

    suspend fun reportSecurityFindings(
        codes: List<String>,
        timeoutMs: Long = 10000L
    ): Result<Unit> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        val findings = codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)
        if (findings.isEmpty()) {
            return Result.failure(IllegalArgumentException("security_findings_empty"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).reportSecurityFindings(
                    accountEndpoint("/api/account/security-report"),
                    SecurityFindingReportRequest(
                        deviceId = accountId(),
                        codes = findings
                    ),
                    SecurityReportRequestTag
                )
            }
            if (!response.ok) throw IllegalStateException(response.error ?: "security_report_failed")
        }
    }

    suspend fun reportTraffic(
        sessionId: String,
        subscriptionGroupName: String,
        startedAt: Long,
        endedAt: Long,
        uploadBytes: Long,
        downloadBytes: Long,
        timeoutMs: Long = 10000L
    ): Result<TrafficReportResponse> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        val registered = currentAccount()
            ?: return Result.failure(IllegalStateException("account_not_registered"))
        if (registered.accountType == "banned") {
            return Result.failure(IllegalStateException("account_banned"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).reportTraffic(
                    accountEndpoint("/api/account/report"),
                    TrafficReportRequest(
                        deviceId = accountId(),
                        sessionId = sessionId,
                        subscriptionGroupName = subscriptionGroupName.trim(),
                        startedAt = startedAt,
                        endedAt = endedAt,
                        uploadBytes = uploadBytes.coerceAtLeast(0L),
                        downloadBytes = downloadBytes.coerceAtLeast(0L)
                    )
                )
            }
            if (!response.ok) throw IllegalStateException(response.error ?: "traffic_report_failed")
            response
        }
    }

    suspend fun deleteAccount(password: String, timeoutMs: Long = 10000L): Result<Unit> {
        if (isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        val registered = currentAccount()
            ?: return Result.failure(IllegalStateException("account_not_synced"))
        if (password.length !in 8..128) {
            return Result.failure(IllegalArgumentException("invalid_account_password"))
        }
        return runCatching {
            val response: AccountActionResponse = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
                NetworkClient.service(AccountApi::class.java).deleteAccount(
                    accountEndpoint("/api/account/delete"),
                    AccountDeleteRequest(accountId(), registered.uid, password)
                )
            }
            if (!response.ok) throw IllegalStateException(response.error ?: "account_delete_failed")
            clearLocalAccount()
        }
    }

    private fun accountEndpoint(path: String): String =
        AppConfig.BACKEND_URL.trimEnd('/') + path

    private fun persistAccount(account: AccountInfo) {
        require(account.email.isNotBlank() && account.accountType in setOf("formal", "banned")) {
            "account_not_registered"
        }
        val normalized = account.copy(
            accountType = if (account.deviceBlocked) "banned" else account.accountType
        )
        val traffic = normalized.traffic ?: AccountTrafficInfo()
        _accountInfo.value = normalized
        accountPreferences.storeAccount(normalized, traffic)
        NativeSecurityActions.flushPendingFindings(context)
    }

    private fun clearLocalAccount() {
        accountPreferences.clearAccount()
        _accountInfo.value = null
    }
}
