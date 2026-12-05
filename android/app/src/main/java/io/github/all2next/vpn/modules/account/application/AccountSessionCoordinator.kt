package io.github.all2next.vpn.modules.account.application

import android.util.Log
import io.github.all2next.vpn.modules.account.api.AccountSession
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.modules.account.data.AccountManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Owns account actions, and startup authentication state. */
internal class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val accountManager: AccountManager,
    private val serviceRequestTimeoutMs: StateFlow<Long>,
    private val vpnState: StateFlow<VpnState>,
    private val refreshSubscriptions: suspend (Boolean) -> Boolean,
    private val loadStartupData: suspend () -> Unit,
    private val clearAccountCache: suspend () -> Unit,
    private val clearLocalData: suspend () -> Unit
) : AccountSession {
    private val tag = "AccountSessionCoordinator"

    override val accountInfo = accountManager.accountInfo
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
        accountManager.currentAccount() != null || accountManager.isOfflineMode()
    )
    override val startupAccountAuthenticated = _startupAccountAuthenticated.asStateFlow()
    private val _isSwitchingAccount = MutableStateFlow(false)
    override val isSwitchingAccount = _isSwitchingAccount.asStateFlow()
    private val _isDeletingAccount = MutableStateFlow(false)
    override val isDeletingAccount = _isDeletingAccount.asStateFlow()
    private val _accountMessage = MutableStateFlow<String?>(null)
    override val accountMessage = _accountMessage.asStateFlow()

    init {
        scope.launch {
            accountManager.sessionIdentity.combine(accountManager.backendScopeChanges) { identity, backend ->
                identity?.backend == backend
            }.collect { valid ->
                if (!valid && !accountManager.isOfflineMode()) {
                    accountManager.onSessionStateChanged()
                    if (_startupAccountAuthenticated.value) {
                        _startupAccountAuthenticated.value = false
                        if (_accountMessage.value == null) _accountMessage.value = "请重新登录账户"
                        scope.launch { clearAccountCache() }
                    }
                }
            }
        }
    }

    override fun updateNickname(nickname: String) {
        if (_isUpdatingNickname.value || _isActivatingVip.value) return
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
            _isSwitchingAccount.value || _isDeletingAccount.value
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
            _isActivatingVip.value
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
        registrationCode: String,
        emailCode: String
    ) {
        runStartupAccountAction {
            accountManager.registerAccount(
                email = email,
                password = password,
                registrationCode = registrationCode,
                emailCode = emailCode,
                timeoutMs = serviceRequestTimeoutMs.value
            ).getOrThrow()
        }
    }

    override fun sendStartupEmailCode(email: String, reset: Boolean) = startupRecovery(
        "若邮箱符合条件，验证码将发送到该邮箱"
    ) { accountManager.sendPublicEmailCode(email, reset, serviceRequestTimeoutMs.value) }

    override fun resetStartupPassword(email: String, code: String, password: String) = startupRecovery(
        "密码已重置，请返回登录"
    ) { accountManager.resetPassword(email, code, password, serviceRequestTimeoutMs.value) }

    private fun startupRecovery(message: String, action: suspend () -> Result<Unit>) {
        if (_isStartupAccountActionInProgress.value || _startupAccountAuthenticated.value) return
        _isStartupAccountActionInProgress.value = true
        _accountMessage.value = null
        scope.launch {
            try {
                _accountMessage.value = action().fold({ message }, ::startupAccountErrorMessage)
            } finally {
                _isStartupAccountActionInProgress.value = false
            }
        }
    }

    override suspend fun loginDevices() = accountManager.listSessions(serviceRequestTimeoutMs.value)
    override suspend fun revokeDeviceSession(id: String) = accountManager.revokeSession(id, serviceRequestTimeoutMs.value)
    override suspend fun logout(all: Boolean) = accountManager.logout(all, serviceRequestTimeoutMs.value)
    override suspend fun sendVerificationCode() = accountManager.sendVerificationCode(serviceRequestTimeoutMs.value)
    override suspend fun verifyEmail(code: String) = accountManager.verifyEmail(code, serviceRequestTimeoutMs.value)
    override suspend fun changePassword(current: String, replacement: String) =
        accountManager.changePassword(current, replacement, serviceRequestTimeoutMs.value)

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
        _offlineModeEnabled.value = false
        _startupAccountAuthenticated.value = false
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
                Log.w(tag, "Startup account action failed", error)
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
        if (_isSwitchingAccount.value || _isDeletingAccount.value || _isActivatingVip.value) return
        if (vpnState.value != VpnState.DISCONNECTED) {
            _accountMessage.value = "请先断开 VPN，再切换账户"
            return
        }
        scope.launch {
            _isSwitchingAccount.value = true
            _accountMessage.value = null
            try {
                val result = accountManager.loginAccount(
                    email = email,
                    password = password,
                    timeoutMs = serviceRequestTimeoutMs.value
                )
                result.onFailure { error ->
                    Log.w(tag, "Failed to switch account", error)
                    _accountMessage.value = accountActionErrorMessage(error)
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

    override fun deleteAccount(password: String, onDeleted: () -> Unit) {
        if (_isDeletingAccount.value || _isSwitchingAccount.value || _isActivatingVip.value) return
        if (vpnState.value != VpnState.DISCONNECTED) {
            _accountMessage.value = "请先断开 VPN，再注销账户"
            return
        }
        scope.launch {
            _isDeletingAccount.value = true
            _accountMessage.value = null
            try {
                val result = accountManager.deleteAccount(
                    password = password,
                    timeoutMs = serviceRequestTimeoutMs.value
                )
                result.onFailure { error ->
                    Log.w(tag, "Failed to delete account", error)
                    _accountMessage.value = accountActionErrorMessage(error)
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
        "invalid_password" -> "请输入有效密码"
        "device_banned" -> "当前设备已被封禁"
        "registration_disabled",
        "registration_code_required",
        "invalid_registration_code",
        "formal_registration_closed",
        "invalid_registration_credentials" -> accountRegistrationErrorMessage(error)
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
            "account_not_found" -> "账户不存在，请重新同步账户"
            else -> error.message ?: "注册失败"
        }
    }

    private fun accountActionErrorMessage(error: Throwable): String {
        return when (error.message) {
            "offline_mode_enabled" -> "离线模式下无法访问后台服务"
            "backend_url_missing" -> "未配置服务地址"
            "invalid_login_credentials" -> "邮箱或密码错误"
            "device_binding_conflict" -> "此设备标识已绑定，请先用其原账户登录"
            "device_limit_reached" -> "在线设备数量已达上限，请从已登录设备撤销一个会话"
            "invalid_account_password" -> "当前账户密码错误"
            "account_banned" -> "账户已被封禁，无法切换"
            "account_not_found" -> "账户不存在，请重新同步账户"
            "account_not_registered" -> "账号已失效，请使用邮箱登录"
            "invalid_vip_activation_request" -> "VIP 卡密格式无效"
            "invalid_or_used_vip_card" -> "VIP 卡密无效或已兑换"
            "vip_activation_failed" -> "VIP 激活失败，请稍后重试"
            else -> accountSecurityMessage(error)
        }
    }

    private companion object {
        const val ACCOUNT_OVERVIEW_SYNC_COOLDOWN_MS = 60_000L
    }
}

internal fun accountSecurityMessage(error: Throwable): String = when (error.message) {
    "password_length" -> "新密码需要 15～128 个字符"
    "password_blocked" -> "此密码太常见，请选择其他密码"
    "invalid_email_code" -> "验证码无效或已过期"
    "mail_unavailable" -> "邮件服务暂不可用"
    "auth_rate_limited" -> "操作过于频繁，请稍后再试"
    "invalid_device_proof", "invalid_dpop_proof" -> "设备签名验证失败，请确认系统日期和时间"
    "device_key_unavailable" -> "无法读取设备安全密钥，请重新登录"
    "session_expired", "session_required", "session_changed" -> "登录会话已失效，请重新登录"
    "invalid_account_password" -> "当前密码错误"
    "account_request_timeout" -> "请求超时，请稍后再试"
    else -> "账户操作失败，请稍后再试"
}
