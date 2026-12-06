package io.github.all2next.vpn.modules.account.api

import kotlinx.coroutines.flow.StateFlow

internal interface AccountSession {
    val accountInfo: StateFlow<AccountInfo?>
    val accountDevices: StateFlow<AccountDevicesState>
    val offlineModeEnabled: StateFlow<Boolean>
    val isActivatingVip: StateFlow<Boolean>
    val isUpdatingNickname: StateFlow<Boolean>
    val isSyncingAccount: StateFlow<Boolean>
    val isStartupAccountActionInProgress: StateFlow<Boolean>
    val startupAccountAuthenticated: StateFlow<Boolean>
    val isSwitchingAccount: StateFlow<Boolean>
    val isDeletingAccount: StateFlow<Boolean>
    val accountMessage: StateFlow<String?>

    fun updateNickname(nickname: String)
    fun activateVipCard(code: String)
    fun syncCurrentAccount()
    fun syncAccountOnOverviewEntry()
    fun refreshAccountDevices(force: Boolean = false)
    fun loginAtStartup(email: String, password: String)
    fun registerAtStartup(email: String, password: String, registrationCode: String)
    fun continueOfflineAtStartup()
    fun exitOfflineMode()
    fun clearAccountMessage()
    fun switchAccount(email: String, password: String)
    fun deleteAccount(password: String, onDeleted: () -> Unit = {})
}
