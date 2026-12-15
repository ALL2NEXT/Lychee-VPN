package io.github.all2next.vpn.app.navigation.settings

import io.github.all2next.vpn.modules.account.api.AccountSession
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.modules.account.ui.*
import io.github.all2next.vpn.modules.notification.api.Notifications
import io.github.all2next.vpn.modules.settings.update.checkForAppUpdate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.modules.notification.ui.NotificationCenterContent
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.modules.settings.ui.AboutSettingsContent
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.notification.api.ClientNotification

enum class AccountSettingsPage(val routeKey: String, val title: String) {
    OVERVIEW("overview", "我的"),
    ACCOUNT_INFO("account", "账户信息"),
    VIP("vip", "VIP 会员"),
    TRAFFIC("traffic", "流量信息"),
    DEVICES("devices", "已登录设备"),
    DEVICE_INFO("device", "设备详情"),
    NOTIFICATIONS("notifications", "通知"),
    ABOUT("about", "关于")
}

@Composable
internal fun AccountSettingsScreen(
    session: AccountSession,
    notificationCenter: Notifications,
    updateBackendUrl: (String) -> Boolean,
    backendSettingsFlow: StateFlow<BackendAppSettings>,
    refreshNodes: (((OfficialSubscriptionRefreshResult) -> Unit) -> Unit),
    onBack: () -> Unit,
    onAccountDeleted: () -> Unit,
    page: AccountSettingsPage = AccountSettingsPage.OVERVIEW,
    onOpenPage: (AccountSettingsPage) -> Unit = {},
    onOpenDevice: (Long) -> Unit = {},
    selectedDeviceId: Long? = null,
    bottomContentPadding: Dp = 0.dp,
    reselectEvents: Flow<Unit> = emptyFlow()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val accountInfo by session.accountInfo.collectAsStateWithLifecycle()
    val activeSession by session.activeSession.collectAsStateWithLifecycle(initialValue = null)
    val accountDevicesState by session.accountDevices.collectAsStateWithLifecycle()
    val isUpdatingNickname by session.isUpdatingNickname.collectAsStateWithLifecycle()
    val isSyncingAccount by session.isSyncingAccount.collectAsStateWithLifecycle()
    val isActivatingVip by session.isActivatingVip.collectAsStateWithLifecycle()
    val isDeletingAccount by session.isDeletingAccount.collectAsStateWithLifecycle()
    val isLoggingOut by session.isLoggingOut.collectAsStateWithLifecycle()
    val accountMessage by session.accountMessage.collectAsStateWithLifecycle()
    val backendSettings by backendSettingsFlow.collectAsStateWithLifecycle()
    val offlineModeEnabled by session.offlineModeEnabled.collectAsStateWithLifecycle()
    val notifications by notificationCenter.clientNotifications.collectAsStateWithLifecycle()
    val notificationUnreadCount by notificationCenter.notificationUnreadCount.collectAsStateWithLifecycle()
    val isLoadingNotifications by notificationCenter.isLoadingNotifications.collectAsStateWithLifecycle()
    val notificationError by notificationCenter.notificationError.collectAsStateWithLifecycle()
    var showBackendDialog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val overviewScrollState = rememberScrollState()
    LaunchedEffect(reselectEvents, page) {
        if (page == AccountSettingsPage.OVERVIEW) {
            reselectEvents.collect { overviewScrollState.animateScrollTo(0) }
        }
    }
    var selectedNotification by remember { mutableStateOf<ClientNotification?>(null) }
    var backendUrlDraft by remember { mutableStateOf(AppConfig.BACKEND_URL) }
    val account = accountInfo
    val deviceSession = activeSession?.takeIf { it.uid == account?.uid }
    var nickname by remember(accountInfo?.uid, accountInfo?.nickname) {
        mutableStateOf(accountInfo?.nickname.orEmpty())
    }
    var vipCode by remember(accountInfo?.uid) { mutableStateOf("") }
    var deletePassword by remember(accountInfo?.uid) { mutableStateOf("") }
    var showNicknameDialog by remember(accountInfo?.uid) { mutableStateOf(false) }
    var showDeleteConfirmation by remember(accountInfo?.uid) { mutableStateOf(false) }

    val onCheckUpdate: () -> Unit = {
        if (!isCheckingUpdate) {
            coroutineScope.launch {
                isCheckingUpdate = true
                try {
                    checkForAppUpdate().fold(
                        onSuccess = { result ->
                            if (!result.updateAvailable) {
                                Toast.makeText(
                                    context,
                                    "当前已是最新版本（${result.currentVersion}）",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                val downloadUri = Uri.parse(result.downloadUrl)
                                val downloadScheme = downloadUri.scheme?.lowercase()
                                if (
                                    (downloadScheme != "http" && downloadScheme != "https") ||
                                    downloadUri.host.isNullOrBlank()
                                ) {
                                    Toast.makeText(context, "后台下载链接无效", Toast.LENGTH_LONG).show()
                                } else {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, downloadUri))
                                    }.onFailure {
                                        Toast.makeText(context, "无法打开应用下载链接", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        onFailure = { error ->
                            val message = when (error.message) {
                                "backend_url_missing" -> "未设置后台地址"
                                "app_update_not_configured" -> "后台尚未配置最新版本及下载链接"
                                "invalid_app_version" -> "版本号格式无效，无法比较"
                                else -> "检查更新失败，请检查网络后重试"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    )
                } finally {
                    isCheckingUpdate = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        session.clearAccountMessage()
    }

    LaunchedEffect(accountInfo?.uid, accountInfo?.nickname) {
        nickname = accountInfo?.nickname.orEmpty()
        showNicknameDialog = false
    }

    LaunchedEffect(accountInfo?.uid, accountInfo?.email) {
        selectedNotification = null
        deletePassword = ""
        showNicknameDialog = false
        showDeleteConfirmation = false
    }

    LaunchedEffect(accountInfo?.uid, accountInfo?.vipExpiresAt) {
        vipCode = ""
    }

    LaunchedEffect(page, accountInfo?.uid, offlineModeEnabled, selectedDeviceId) {
        if (offlineModeEnabled || accountInfo == null) {
            notificationCenter.clearClientNotifications()
        } else {
            if (page == AccountSettingsPage.OVERVIEW) {
                session.syncAccountOnOverviewEntry()
            }
            if (page == AccountSettingsPage.OVERVIEW || page == AccountSettingsPage.NOTIFICATIONS) {
                notificationCenter.refreshClientNotifications(force = page == AccountSettingsPage.NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(page, deviceSession, offlineModeEnabled, selectedDeviceId) {
        if (deviceSession == null || offlineModeEnabled) return@LaunchedEffect
        when (page) {
            AccountSettingsPage.OVERVIEW -> session.refreshAccountDevices(force = false)
            AccountSettingsPage.DEVICES, AccountSettingsPage.DEVICE_INFO -> session.refreshAccountDevices(force = true)
            else -> Unit
        }
    }

    DisposableEffect(lifecycleOwner, page, accountInfo?.uid, offlineModeEnabled) {
        if (offlineModeEnabled || accountInfo == null ||
            (page != AccountSettingsPage.OVERVIEW && page != AccountSettingsPage.NOTIFICATIONS &&
                page != AccountSettingsPage.DEVICES && page != AccountSettingsPage.DEVICE_INFO)
        ) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (page == AccountSettingsPage.OVERVIEW) {
                        session.syncAccountOnOverviewEntry()
                    }
                    if (page == AccountSettingsPage.OVERVIEW) {
                        session.refreshAccountDevices(force = false)
                    } else if (page == AccountSettingsPage.DEVICES || page == AccountSettingsPage.DEVICE_INFO) {
                        session.refreshAccountDevices(force = true)
                    }
                    if (page == AccountSettingsPage.OVERVIEW || page == AccountSettingsPage.NOTIFICATIONS) {
                        notificationCenter.refreshClientNotifications()
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    val normalizedNickname = nickname.trim()
    val canSaveNickname = account != null &&
        normalizedNickname.isNotBlank() &&
        normalizedNickname.length <= 24 &&
        normalizedNickname != account.nickname &&
        account.accountType != "banned" &&
        !isUpdatingNickname
    val normalizedVipCode = vipCode.trim().uppercase().replace("-", "").replace(" ", "")
    val canActivateVip = account != null &&
        account.accountType != "banned" &&
        normalizedVipCode.matches(Regex("^VIP[A-HJ-NP-Z2-9]{12}$")) &&
        !isActivatingVip &&
        !isSyncingAccount &&
        !isUpdatingNickname &&
        !isDeletingAccount
    val canStartDeleteAccount = account != null &&
        account.accountType != "banned" &&
        !isDeletingAccount
    val isAboutPage = page == AccountSettingsPage.ABOUT
    val isDevicePage = page == AccountSettingsPage.DEVICES || page == AccountSettingsPage.DEVICE_INFO
    val isOverviewPage = page == AccountSettingsPage.OVERVIEW ||
        (offlineModeEnabled && !isAboutPage && !isDevicePage)
    val visibleDevicesState = accountDevicesState.takeIf { deviceSession != null && it.accountUid == deviceSession.uid }
        ?: AccountDevicesState()
    AppScreenScaffold(
        title = if (isOverviewPage) "我的" else page.title,
        titleFontSize = if (isOverviewPage) 30.sp else 20.sp,
        onBack = onBack,
        showBackNavigation = !isOverviewPage,
        contentWindowInsets = if (bottomContentPadding > 0.dp) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        contentPadding = PaddingValues(vertical = if (isOverviewPage) 14.dp else 0.dp),
        actions = {
            if (!offlineModeEnabled && account != null && page == AccountSettingsPage.OVERVIEW) {
                Box {
                    IconButton(onClick = { onOpenPage(AccountSettingsPage.NOTIFICATIONS) }) {
                        Icon(
                            imageVector = Icons.Outlined.Email,
                            contentDescription = if (notificationUnreadCount > 0) "通知，有未读消息" else "通知"
                        )
                    }
                    if (notificationUnreadCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-8).dp, y = 8.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.error)
                                .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                        )
                    }
                }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(overviewScrollState)
                .padding(bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(if (isOverviewPage) 14.dp else 0.dp)
        ) {
            accountMessage?.let { message ->
                Text(
                    text = message,
                    modifier = Modifier.padding(
                        start = 24.dp,
                        end = 24.dp,
                        top = if (isOverviewPage) 0.dp else 18.dp
                    ),
                    color = if (
                        message.contains("成功") ||
                            message.contains("已更新") ||
                            message.contains("已同步")
                    ) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    fontSize = 13.sp
                )
            }
            if (isAboutPage) {
                AboutSettingsContent(
                    githubUrl = backendSettings.githubUrl,
                    websiteUrl = backendSettings.websiteUrl,
                    feedbackEmail = backendSettings.feedbackEmail,
                    feedbackUrl = backendSettings.feedbackUrl,
                    telegramUrl = backendSettings.telegramUrl,
                    onOpenBackendDialog = {
                        backendUrlDraft = AppConfig.BACKEND_URL
                        showBackendDialog = true
                    }
                )
            } else if (isDevicePage && (
                    offlineModeEnabled || account == null || account.accountType != "formal" || account.deviceBlocked
                )
            ) {
                AccountDevicesUnavailableContent(
                    if (offlineModeEnabled) "离线模式下无法读取账户设备" else "当前账户不可用，请重新登录后重试"
                )
            } else if (offlineModeEnabled) {
                OfflineAccountSettingsOverviewContent(
                    onSwitchToOnline = session::exitOfflineMode,
                    onAbout = { onOpenPage(AccountSettingsPage.ABOUT) },
                    isCheckingUpdate = isCheckingUpdate,
                    onCheckUpdate = onCheckUpdate
                )
            } else if (account == null) {
                AccountSettingsLoadingContent()
            } else {
                when (page) {
                    AccountSettingsPage.OVERVIEW -> AccountSettingsOverviewContent(
                        account = account,
                        isDeletingAccount = isDeletingAccount,
                        isLoggingOut = isLoggingOut,
                        canStartDeleteAccount = canStartDeleteAccount,
                        onOpenAccountInfo = { onOpenPage(AccountSettingsPage.ACCOUNT_INFO) },
                        onOpenVip = { onOpenPage(AccountSettingsPage.VIP) },
                        onOpenTraffic = { onOpenPage(AccountSettingsPage.TRAFFIC) },
                        accountDevices = visibleDevicesState,
                        onOpenDevices = { onOpenPage(AccountSettingsPage.DEVICES) },
                        onAbout = { onOpenPage(AccountSettingsPage.ABOUT) },
                        isCheckingUpdate = isCheckingUpdate,
                        onCheckUpdate = onCheckUpdate,
                        onLogout = session::logout,
                        onDeleteAccount = { showDeleteConfirmation = true }
                    )
                    AccountSettingsPage.ACCOUNT_INFO -> AccountInfoDetailContent(
                        account = account,
                        isUpdatingNickname = isUpdatingNickname,
                        onEditNickname = {
                            nickname = account.nickname
                            showNicknameDialog = true
                        }
                    )
                    AccountSettingsPage.VIP -> VipDetailContent(
                        account = account,
                        vipCode = vipCode,
                        isActivatingVip = isActivatingVip,
                        canActivateVip = canActivateVip,
                        onVipCodeChange = { value ->
                            vipCode = value.uppercase().filterNot { it.isWhitespace() || it == '-' }.take(15)
                        },
                        onActivate = { session.activateVipCard(normalizedVipCode) }
                    )
                    AccountSettingsPage.TRAFFIC -> TrafficDetailContent(account = account)
                    AccountSettingsPage.DEVICES -> AccountDeviceListContent(
                        state = visibleDevicesState,
                        onRetry = { session.refreshAccountDevices(force = true) },
                        onOpenDevice = { device -> onOpenDevice(device.id) },
                        onRevokeDevice = session::revokeAccountDevice,
                        onRevokeOthers = session::revokeOtherAccountDevices
                    )
                    AccountSettingsPage.DEVICE_INFO -> {
                        val selectedDevice = visibleDevicesState.devices
                            .firstOrNull { it.id == selectedDeviceId }
                        if (selectedDevice != null && visibleDevicesState.isLoaded &&
                            !visibleDevicesState.isLoading && visibleDevicesState.error == null
                        ) {
                            ClientInfoDetailContent(device = selectedDevice)
                        } else {
                            AccountDeviceDetailUnavailableContent(
                                state = visibleDevicesState,
                                onRetry = { session.refreshAccountDevices(force = true) }
                            )
                        }
                    }
                    AccountSettingsPage.NOTIFICATIONS -> NotificationCenterContent(
                        notifications = notifications,
                        unreadCount = notificationUnreadCount,
                        isLoading = isLoadingNotifications,
                        error = notificationError,
                        onRetry = { notificationCenter.refreshClientNotifications(force = true) },
                        onMarkAllRead = notificationCenter::markAllClientNotificationsRead,
                        onOpenNotification = { notification ->
                            notificationCenter.markClientNotificationRead(notification.id)
                            selectedNotification = notification
                        }
                    )
                    AccountSettingsPage.ABOUT -> Unit
                }
            }
        }
    }
    selectedNotification?.let { notification ->
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { selectedNotification = null },
            title = { Text(notification.title) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (notification.level == "important") {
                        Text(
                            "重要通知",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp
                        )
                    }
                    Text(notification.body)
                }
            },
            confirmButton = {
                DialogAction(onClick = { selectedNotification = null }) { Text("知道了") }
            }
        )
    }
    if (showBackendDialog) {
        AppAlertDialog(
            onDismissRequest = { showBackendDialog = false },
            title = { Text("切换后台") },
            text = {
                OutlinedTextField(
                    value = backendUrlDraft,
                    onValueChange = { backendUrlDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("后端地址") },
                    placeholder = { Text("https://example.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
            },
            confirmButton = {
                DialogAction(
                    onClick = {
                        if (!updateBackendUrl(backendUrlDraft)) {
                            Toast.makeText(
                                context,
                                "后端地址无效，请输入域名或 http(s) 地址",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            showBackendDialog = false
                            Toast.makeText(context, "后端地址已切换，正在刷新订阅", Toast.LENGTH_SHORT).show()
                            refreshNodes { result ->
                                val message = when (result) {
                                    OfficialSubscriptionRefreshResult.UPDATED -> "官方订阅已更新"
                                    OfficialSubscriptionRefreshResult.SECURITY_BLOCKED ->
                                        "检测到设备环境异常，官方订阅获取已被安全策略拦截。请处理异常后重试。"
                                    OfficialSubscriptionRefreshResult.BUSY -> "当前操作繁忙，请稍后重试"
                                    OfficialSubscriptionRefreshResult.FAILED -> "官方订阅更新失败，请检查网络后重试"
                                }
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text("保存并切换")
                }
            },
            dismissButton = {
                DialogAction(onClick = { showBackendDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
    if (showNicknameDialog && account != null) {
        AppAlertDialog(
            onDismissRequest = { if (!isUpdatingNickname) showNicknameDialog = false },
            title = { Text("修改昵称") },
            text = {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { value ->
                        if (value.length <= 24) nickname = value
                    },
                    label = { Text("昵称") },
                    supportingText = { Text("${nickname.length}/24") },
                    singleLine = true,
                    enabled = !isUpdatingNickname,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                DialogAction(
                    onClick = { session.updateNickname(normalizedNickname) },
                    enabled = canSaveNickname
                ) {
                    Text(if (isUpdatingNickname) "保存中…" else "保存")
                }
            },
            dismissButton = {
                DialogAction(
                    onClick = { showNicknameDialog = false },
                    enabled = !isUpdatingNickname
                ) {
                    Text("取消")
                }
            }
        )
    }

    if (showDeleteConfirmation && account != null) {
        AppAlertDialog(
            onDismissRequest = { if (!isDeletingAccount) showDeleteConfirmation = false },
            title = { Text("注销账户并清除数据后退出") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("账户数据、流量记录和本地数据将永久删除，注销成功后软件会立即退出。此操作不可恢复。")
                    OutlinedTextField(
                        value = deletePassword,
                        onValueChange = { if (it.length <= 128) deletePassword = it },
                        label = { Text("当前账户密码") },
                        supportingText = { Text("注销账户时必须填写") },
                        singleLine = true,
                        enabled = !isDeletingAccount,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    enabled = !isDeletingAccount && deletePassword.length in 8..128,
                    onClick = {
                        showDeleteConfirmation = false
                        session.deleteAccount(deletePassword, onAccountDeleted)
                    }
                ) {
                    Text(
                        if (isDeletingAccount) "注销中…" else "注销账户并清除数据后退出"
                    )
                }
            },
            dismissButton = {
                DialogAction(
                    enabled = !isDeletingAccount,
                    onClick = { showDeleteConfirmation = false }
                ) {
                    Text("取消")
                }
            }
        )
    }
}
