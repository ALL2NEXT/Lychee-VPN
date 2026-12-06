package io.github.all2next.vpn.modules.account.application

import android.util.Log
import io.github.all2next.vpn.modules.account.api.AccountSession
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.modules.account.data.AccountManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Owns account actions, and startup authentication state. */
internal class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val accountManager: AccountManager,
    private val serviceRequestTimeoutMs: StateFlow<Long>,
    private val vpnState: StateFlow<VpnState>,
    private val refreshSubscriptions: suspend (Boolean) -> Boolean,
    private val loadStartupData: suspend () -> Unit,
    private val clearLocalData: suspend () -> Unit
) : AccountSession {
    private val tag = "AccountSessionCoordinator"

    override val accountInfo = accountManager.accountInfo
    override val accountDevices = accountManager.accountDevices
    private var lastOverviewSyncUid = ""
    private var lastOverviewSyncAt = 0L
    private val _offlineModeEnabled = MutableStateFlow(accountManager.isOfflineMode())
    override val offlineModeEnabled = _offlineModeEnabled.asStateFlow()
    private val _isActivatingVip = MutableStateFlow(false)
    override val isActivatingVip = _isActivatingVip.asStateFlow()
    private val _isUpdatingNickname = MutableStateFlow(false)
    override val isUpdatingNickname = _isUpdatingNickname.asStateFlow()
    private val _isSyncingAccount = MutableStateFlow(false)
    override val isSyncingAccount = _isSyncingAccount.asStateFlow()
    private val _isStartupAccountActionInProgress = MutableStateFlow(false)
    override val isStartupAccountActionInProgress = _isStartupAccountActionInProgress.asStateFlow()
    private val _startupAccountAuthenticated = MutableStateFlow(
        accountManager.requestSession() != null || accountManager.isOfflineMode()
    )
    override val startupAccountAuthenticated = _startupAccountAuthenticated.asStateFlow()
    private val _isSwitchingAccount = MutableStateFlow(false)
    override val isSwitchingAccount = _isSwitchingAccount.asStateFlow()
    private val _isDeletingAccount = MutableStateFlow(false)
    override val isDeletingAccount = _isDeletingAccount.asStateFlow()
    private val _isLoggingOut = MutableStateFlow(false)
    override val isLoggingOut = _isLoggingOut.asStateFlow()
    private val _registrationSettings = MutableStateFlow(BackendAppSettings())
    override val registrationSettings = _registrationSettings.asStateFlow()
    private val _accountMessage = MutableStateFlow<String?>(null)
    override val accountMessage = _accountMessage.asStateFlow()

    init {
        scope.launch {
            accountManager.sessionStatus.collectLatest { state ->
                _startupAccountAuthenticated.value = state.ref != null || accountManager.isOfflineMode()
                if (state.ref == null) {
                    accountManager.clearAccountDevices()
                    state.loginReason?.let { _accountMessage.value = accountActionErrorMessage(IllegalStateException(it)) }
                    if (!accountManager.isOfflineMode()) refreshRegistrationSettings()
                }
            }
        }
    }

    private suspend fun refreshRegistrationSettings() {
        _registrationSettings.value = BackendAppSettings()
        runCatching { accountManager.registrationSettings(serviceRequestTimeoutMs.value) }
            .onSuccess { _registrationSettings.value = it }
    }

    override fun updateNickname(nickname: String) {
        if (_isUpdatingNickname.value || _isActivatingVip.value || _isLoggingOut.value) return
        scope.launch {
            _isUpdatingNickname.value = true
            _accountMessage.value = null
            try {
                accountManager.updateNickname(
                    nickname = nickname,
                    timeoutMs = serviceRequestTimeoutMs.value
                ).onFailure { error ->
                    Log.w(tag, "Failed to update nickname", error)
                    _accountMessage.value = error.message ?: "昵称修改失败"
                }.onSuccess {
                    _accountMessage.value = "昵称已更新"
                }
            } finally {
                _isUpdatingNickname.value = false
            }
        }
    }

    override fun activateVipCard(code: String) {
        if (
            _isActivatingVip.value || _isSyncingAccount.value || _isUpdatingNickname.value ||
            _isSwitchingAccount.value || _isDeletingAccount.value || _isLoggingOut.value
        ) return
        scope.launch {
            _isActivatingVip.value = true
            _accountMessage.value = null
            try {
                accountManager.activateVipCard(
                    code = code,
                    timeoutMs = serviceRequestTimeoutMs.value
                ).onSuccess {
                    _accountMessage.value = "VIP 激活成功，有效期已更新"
                    refreshSubscriptions(true)
                }.onFailure { error ->
                    Log.w(tag, "Failed to activate VIP card", error)
                    _accountMessage.value = accountActionErrorMessage(error)
                }
            } finally {
                _isActivatingVip.value = false
            }
        }
    }

    override fun syncCurrentAccount() {
        if (
            _isSyncingAccount.value ||
            _isUpdatingNickname.value ||
            _isSwitchingAccount.value ||
            _isDeletingAccount.value ||
            _isActivatingVip.value || _isLoggingOut.value
        ) return
        scope.launch {
            _isSyncingAccount.value = true
            _accountMessage.value = null
            try {
                accountManager.syncCurrentAccount(
                    timeoutMs = serviceRequestTimeoutMs.value
                ).onSuccess {
                    _accountMessage.value = "账户信息已同步"
                    refreshSubscriptions(true)
                }.onFailure { error ->
                    Log.w(tag, "Failed to sync account information", error)
                    _accountMessage.value = accountActionErrorMessage(error)
                }
            } finally {
                _isSyncingAccount.value = false
            }
        }
    }

    /** 移除顶栏刷新图标后，在打开“我的”页时低频同步账户状态。 */
    override fun syncAccountOnOverviewEntry() {
        val current = accountManager.currentAccount() ?: return
        if (accountManager.isOfflineMode() || _isSyncingAccount.value ||
            _isUpdatingNickname.value ||
            _isSwitchingAccount.value || _isDeletingAccount.value || _isActivatingVip.value
        ) return

        val now = System.currentTimeMillis()
        if (lastOverviewSyncUid != current.uid) {
            lastOverviewSyncUid = current.uid
            lastOverviewSyncAt = 0L
        }
        if (now - lastOverviewSyncAt < ACCOUNT_OVERVIEW_SYNC_COOLDOWN_MS) return
        lastOverviewSyncAt = now

        scope.launch {
            val previous = accountManager.currentAccount()
            _isSyncingAccount.value = true
            try {
                accountManager.syncCurrentAccount(
                    timeoutMs = serviceRequestTimeoutMs.value
                ).onSuccess { synced ->
                    val accessChanged = previous == null ||
                        previous.accountType != synced.accountType ||
                        previous.deviceBlocked != synced.deviceBlocked ||
                        previous.vipActive != synced.vipActive ||
                        previous.vipExpiresAt != synced.vipExpiresAt
                    if (accessChanged) {
                        refreshSubscriptions(true)
                    }
                }.onFailure { error ->
                    Log.w(tag, "Failed to sync account when opening My page", error)
                }
            } finally {
                _isSyncingAccount.value = false
            }
        }
    }

    override fun refreshAccountDevices(force: Boolean) {
        if (accountManager.isOfflineMode() || accountManager.currentAccount() == null) {
            accountManager.clearAccountDevices()
            return
        }
        if (accountManager.accountDevices.value.isLoading) return
        scope.launch {
            if (accountManager.accountDevices.value.isLoading) return@launch
            accountManager.refreshAccountDevices(
                timeoutMs = serviceRequestTimeoutMs.value,
                force = force
            ).onFailure { error ->
                if (error.message != "account_changed" && error.message != "offline_mode_enabled") {
                    Log.w(tag, "Failed to load account devices", error)
                }
            }
        }
    }

    override fun loginAtStartup(email: String, password: String) {
        runStartupAccountAction {
            accountManager.loginAccount(
                email = email,
                password = password,
                timeoutMs = serviceRequestTimeoutMs.value
            ).getOrThrow()
        }
    }

    override fun registerAtStartup(
        email: String,
        password: String,
        registrationCode: String
    ) {
        runStartupAccountAction {
            accountManager.registerAccount(
                email = email,
                password = password,
                registrationCode = registrationCode,
                timeoutMs = serviceRequestTimeoutMs.value
            ).getOrThrow()
        }
    }

    override fun continueOfflineAtStartup() {
        if (_isStartupAccountActionInProgress.value || _startupAccountAuthenticated.value) return
        // 仅保存本地状态并进入主界面，不调用账户或订阅后台端点。
        accountManager.setOfflineMode(true)
        _offlineModeEnabled.value = true
        _accountMessage.value = null
        _startupAccountAuthenticated.value = true
    }

    override fun exitOfflineMode() {
        if (!accountManager.isOfflineMode()) return
        accountManager.setOfflineMode(false)
        accountManager.clearAccountDevices()
        _offlineModeEnabled.value = false
        _startupAccountAuthenticated.value = accountManager.requestSession() != null
        scope.launch {
            if (_startupAccountAuthenticated.value) loadStartupData() else refreshRegistrationSettings()
        }
    }

    private fun runStartupAccountAction(action: suspend () -> AccountInfo) {
        if (_isStartupAccountActionInProgress.value || _startupAccountAuthenticated.value) return
        scope.launch {
            _isStartupAccountActionInProgress.value = true
            _accountMessage.value = null
            try {
                action()
                _offlineModeEnabled.value = accountManager.isOfflineMode()
                _startupAccountAuthenticated.value = true
                scope.launch { loadStartupData() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(tag, "Startup account action failed: ${error.javaClass.simpleName}")
                _accountMessage.value = startupAccountErrorMessage(error)
            } finally {
                _isStartupAccountActionInProgress.value = false
            }
        }
    }

    override fun clearAccountMessage() {
        _accountMessage.value = null
    }

    override fun switchAccount(email: String, password: String) {
        if (_isSwitchingAccount.value || _isDeletingAccount.value || _isActivatingVip.value || _isLoggingOut.value) return
        if (vpnState.value != VpnState.DISCONNECTED) {
            _accountMessage.value = "请先断开 VPN，再切换账户"
            return
        }
        scope.launch {
            _isSwitchingAccount.value = true
            _accountMessage.value = null
            accountManager.clearAccountDevices()
            try {
                val result = accountManager.loginAccount(
                    email = email,
                    password = password,
                    timeoutMs = serviceRequestTimeoutMs.value
                )
                result.onFailure { error ->
                    Log.w(tag, "Failed to switch account: ${error.javaClass.simpleName}")
                    _accountMessage.value = accountActionErrorMessage(error)
                    refreshAccountDevices(force = true)
                }
                if (result.isSuccess) {

                    val refreshed = refreshSubscriptions(true)
                    _accountMessage.value = if (refreshed) {
                        "账户切换成功"
                    } else {
                        "账户切换成功，但订阅线路刷新失败"
                    }
                }
            } finally {
                _isSwitchingAccount.value = false
            }
        }
    }

    override fun logout() {
        if (_isLoggingOut.value || _isSwitchingAccount.value || _isDeletingAccount.value) return
        scope.launch {
            _isLoggingOut.value = true
            _accountMessage.value = null
            try {
                accountManager.logout(serviceRequestTimeoutMs.value).fold(
                    onSuccess = { _accountMessage.value = "已退出登录" },
                    onFailure = { _accountMessage.value = accountActionErrorMessage(it) }
                )
            } finally {
                _isLoggingOut.value = false
            }
        }
    }

    override fun deleteAccount(password: String, onDeleted: () -> Unit) {
        if (_isDeletingAccount.value || _isSwitchingAccount.value || _isActivatingVip.value || _isLoggingOut.value) return
        if (vpnState.value != VpnState.DISCONNECTED) {
            _accountMessage.value = "请先断开 VPN，再注销账户"
            return
        }
        scope.launch {
            _isDeletingAccount.value = true
            _accountMessage.value = null
            accountManager.clearAccountDevices()
            try {
                val result = accountManager.deleteAccount(
                    password = password,
                    timeoutMs = serviceRequestTimeoutMs.value
                )
                result.onFailure { error ->
                    Log.w(tag, "Failed to delete account: ${error.javaClass.simpleName}")
                    _accountMessage.value = accountActionErrorMessage(error)
                    refreshAccountDevices(force = true)
                }
                if (result.isSuccess) {
                    runCatching { clearLocalData() }
                        .onFailure { error ->
                            Log.e(tag, "Failed to clear local application data after account deletion", error)
                        }
                    onDeleted()
                }
            } finally {
                _isDeletingAccount.value = false
            }
        }
    }

    private fun startupAccountErrorMessage(error: Throwable): String = when (error.message) {
        "invalid_email" -> "邮箱格式无效"
        "invalid_password" -> "密码长度需在 8～128 个字符之间"
        "device_banned" -> "当前设备已被封禁"
        "registration_disabled",
        "registration_code_required",
        "invalid_registration_code",
        "formal_registration_closed",
        "invalid_registration_credentials",
        "email_already_bound" -> accountRegistrationErrorMessage(error)
        else -> accountActionErrorMessage(error)
    }

    private fun accountRegistrationErrorMessage(error: Throwable): String {
        return when (error.message) {
            "registration_disabled" -> "用户注册暂未开放"
            "registration_code_required" -> "必须使用管理员发放的注册码注册"
            "invalid_registration_code" -> "注册码无效或已使用"
            "formal_registration_closed" -> "用户注册暂未开放"
            "invalid_registration_credentials" -> "邮箱或密码格式无效"
            "account_banned" -> "账户已被封禁"
            "email_already_bound" -> "该邮箱已注册"
            "account_not_found" -> "账户不存在，请重新同步账户"
            else -> error.message ?: "注册失败"
        }
    }

    private fun accountActionErrorMessage(error: Throwable): String {
        return when (error.message) {
            "offline_mode_enabled" -> "离线模式下无法访问后台服务"
            "backend_url_missing" -> "未配置服务地址"
            "invalid_login_credentials" -> "邮箱或密码错误"
            "invalid_account_password" -> "当前账户密码错误"
            "account_banned" -> "账户已被封禁"
            "device_banned" -> "当前设备已被封禁"
            "session_login_required", "session_expired", "refresh_token_expired", "invalid_refresh_token",
            "session_revoked", "access_token_required" -> "登录已过期，请重新登录"
            "backend_changed" -> "服务地址已切换，请重新登录"
            "session_storage_unavailable" -> "无法读取或保存安全凭证，请重新登录"
            "rate_limited" -> "操作过于频繁，请稍后重试"
            "account_logout_failed" -> "退出登录失败，请重试"
            "account_not_found" -> "账户不存在，请重新同步账户"
            "account_not_registered" -> "账号已失效，请使用邮箱登录"
            "invalid_vip_activation_request" -> "VIP 卡密格式无效"
            "invalid_or_used_vip_card" -> "VIP 卡密无效或已兑换"
            "vip_activation_failed" -> "VIP 激活失败，请稍后重试"
            else -> if (error is java.io.IOException || error is kotlinx.coroutines.TimeoutCancellationException) {
                "暂时无法访问服务，请检查网络后重试"
            } else "账户操作失败"
        }
    }

    private companion object {
        const val ACCOUNT_OVERVIEW_SYNC_COOLDOWN_MS = 60_000L
    }
}
