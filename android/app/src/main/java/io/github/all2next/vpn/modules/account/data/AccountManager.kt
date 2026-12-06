package io.github.all2next.vpn.modules.account.data

import android.content.Context
import android.os.Build
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.data.model.AccountActionResponse
import io.github.all2next.vpn.modules.account.data.model.AccountDeleteRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesRequest
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.data.model.AccountLoginRequest
import io.github.all2next.vpn.modules.account.data.model.AccountProfileUpdateRequest
import io.github.all2next.vpn.modules.account.data.model.AccountRegisterRequest
import io.github.all2next.vpn.modules.account.data.model.AccountRegisterResponse
import io.github.all2next.vpn.modules.account.api.AccountTrafficInfo
import io.github.all2next.vpn.modules.account.data.model.AccountVipActivationRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import retrofit2.Response

/** Keeps the current registered account and device identity. */
internal class AccountManager(
    private val context: Context,
    private val onAccountPersisted: () -> Unit = {}
) : AccountAccess {
    private val accountPreferences = AccountPreferences(context)
    private val accountDevicesMutex = Mutex()
    private val _accountDevices = MutableStateFlow(AccountDevicesState())
    private var lastAccountDevicesFetchAt = 0L
    private var accountDevicesGeneration = 0

    private val _accountInfo = MutableStateFlow(accountPreferences.loadPersistedAccount())
    val accountInfo = _accountInfo.asStateFlow()
    val accountDevices = _accountDevices.asStateFlow()
    override fun currentAccount(): AccountInfo? = _accountInfo.value

    override fun isOfflineMode(): Boolean = accountPreferences.isOfflineMode()

    fun setOfflineMode(enabled: Boolean) {
        accountPreferences.setOfflineMode(enabled)
        if (enabled) clearAccountDevices()
    }

    override fun accountId(): String = accountPreferences.deviceKey()

    override suspend fun syncCurrentAccount(timeoutMs: Long): Result<AccountInfo> {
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

    suspend fun refreshAccountDevices(
        timeoutMs: Long = 25_000L,
        force: Boolean = false
    ): Result<List<AccountDeviceInfo>> = accountDevicesMutex.withLock {
        val account = currentAccount()
        if (isOfflineMode()) {
            clearAccountDevices()
            return@withLock Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (account == null) {
            clearAccountDevices()
            return@withLock Result.failure(IllegalStateException("account_not_synced"))
        }
        if (account.accountType != "formal" || account.deviceBlocked) {
            clearAccountDevices()
            return@withLock Result.failure(IllegalStateException("account_access_denied"))
        }
        if (AppConfig.BACKEND_URL.isBlank()) {
            _accountDevices.value = _accountDevices.value.copy(
                accountUid = account.uid,
                isLoading = false,
                error = "backend_url_missing"
            )
            return@withLock Result.failure(IllegalStateException("backend_url_missing"))
        }

        val now = System.currentTimeMillis()
        val cached = _accountDevices.value.takeIf { it.accountUid == account.uid }
            ?: AccountDevicesState()
        if (!force && cached.accountUid == account.uid && cached.isLoaded && cached.error == null &&
            now - lastAccountDevicesFetchAt < DEVICE_LIST_OVERVIEW_REFRESH_COOLDOWN_MS
        ) {
            return@withLock Result.success(cached.devices)
        }

        _accountDevices.value = cached.copy(
            accountUid = account.uid,
            isLoading = true,
            error = null
        )
        val requestGeneration = accountDevicesGeneration
        try {
            val response = withTimeout(timeoutMs.coerceIn(5000L, 60000L)) {
                NetworkClient.service(AccountApi::class.java).getAccountDevices(
                    accountEndpoint("/api/account/devices"),
                    AccountDevicesRequest(deviceId = accountId())
                )
            }
            if (!response.isSuccessful) {
                val errorBody = response.errorBody()?.string().orEmpty()
                val errorCode = runCatching { JSONObject(errorBody).optString("error") }.getOrDefault("")
                throw IllegalStateException(errorCode.ifBlank { "account_devices_failed" })
            }
            val result = response.body()
            if (result?.ok != true) {
                throw IllegalStateException(result?.error ?: "account_devices_failed")
            }
            if (requestGeneration != accountDevicesGeneration || isOfflineMode() ||
                currentAccount()?.uid != account.uid
            ) {
                return@withLock Result.failure(IllegalStateException("account_changed"))
            }
            val devices = result.devices
                .filter { it.id > 0L }
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<AccountDeviceInfo> { it.isCurrentDevice }
                        .thenByDescending { it.lastSeenAt }
                        .thenByDescending { it.id }
                )
            if (devices.none { it.isCurrentDevice }) {
                throw IllegalStateException("current_device_missing")
            }
            _accountDevices.value = AccountDevicesState(
                accountUid = account.uid,
                devices = devices,
                isLoaded = true
            )
            lastAccountDevicesFetchAt = System.currentTimeMillis()
            Result.success(devices)
        } catch (cancelled: CancellationException) {
            if (requestGeneration == accountDevicesGeneration && currentAccount()?.uid == account.uid) {
                _accountDevices.value = _accountDevices.value.copy(isLoading = false)
            }
            throw cancelled
        } catch (error: Exception) {
            if (requestGeneration == accountDevicesGeneration && !isOfflineMode() &&
                currentAccount()?.uid == account.uid
            ) {
                _accountDevices.value = _accountDevices.value.copy(
                    accountUid = account.uid,
                    isLoading = false,
                    error = error.message ?: "account_devices_failed"
                )
            }
            Result.failure(error)
        }
    }

    fun clearAccountDevices() {
        accountDevicesGeneration += 1
        _accountDevices.value = AccountDevicesState()
        lastAccountDevicesFetchAt = 0L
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
        if (_accountInfo.value?.uid != normalized.uid || normalized.accountType != "formal" || normalized.deviceBlocked) {
            clearAccountDevices()
        }
        val traffic = normalized.traffic ?: AccountTrafficInfo()
        _accountInfo.value = normalized
        accountPreferences.storeAccount(normalized, traffic)
        onAccountPersisted()
    }

    private fun clearLocalAccount() {
        accountPreferences.clearAccount()
        _accountInfo.value = null
        clearAccountDevices()
    }

    private companion object {
        const val DEVICE_LIST_OVERVIEW_REFRESH_COOLDOWN_MS = 60_000L
    }
}
