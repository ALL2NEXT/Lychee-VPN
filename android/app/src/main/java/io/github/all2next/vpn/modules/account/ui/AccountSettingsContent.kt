package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountDevicesError
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.modules.account.api.AccountTrafficInfo
import io.github.all2next.vpn.modules.account.api.AccountTrafficPeriod
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.util.TrafficUsageFormatter

@Composable
internal fun AccountSettingsOverviewContent(
    account: AccountInfo,
    isDeletingAccount: Boolean,
    isLoggingOut: Boolean,
    canStartDeleteAccount: Boolean,
    onOpenAccountInfo: () -> Unit,
    onOpenVip: () -> Unit,
    onOpenTraffic: () -> Unit,
    accountDevices: AccountDevicesState,
    onOpenDevices: () -> Unit,
    onAbout: () -> Unit,
    isCheckingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    onLogout: () -> Unit,
    onDeleteAccount: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupLabel(title = "账户", first = true)
        SettingsLinkRow(
            icon = Icons.Outlined.Person,
            title = accountDisplayName(account),
            subtitle = if (account.email.isBlank()) {
                accountSummaryText(account)
            } else {
                "${accountSummaryText(account)} · ${account.email}"
            },
            onClick = onOpenAccountInfo
        )

        SettingsGroupLabel(title = "会员与流量")
        SettingsLinkRow(
            icon = Icons.Outlined.WorkspacePremium,
            title = "VIP 会员",
            subtitle = vipSummary(account),
            iconTint = MaterialTheme.colorScheme.tertiary,
            onClick = onOpenVip
        )
        SettingsLinkRow(
            icon = Icons.Outlined.BarChart,
            title = "流量信息",
            subtitle = trafficSummary(account.traffic),
            onClick = onOpenTraffic
        )

        SettingsGroupLabel(title = "设备")
        SettingsLinkRow(
            icon = Icons.Outlined.PhoneAndroid,
            title = "已登录设备",
            subtitle = when {
                account.accountType != "formal" || account.deviceBlocked -> "设备数量暂不可用"
                accountDevices.isLoading -> "正在获取设备数量…"
                accountDevices.error != null || !accountDevices.isLoaded -> "设备数量暂不可用"
                else -> "${accountDevices.devices.size} 台设备"
            },
            onClick = onOpenDevices
        )

        SettingsGroupLabel(title = "帮助与支持")
        SettingsLinkRow(
            icon = Icons.Outlined.Info,
            title = "关于",
            subtitle = "应用版本、官网与反馈方式",
            onClick = onAbout
        )
        SettingsOperationRow(
            icon = Icons.Filled.Refresh,
            title = if (isCheckingUpdate) "正在检查更新…" else "检查更新",
            subtitle = "检查并打开最新版本下载链接",
            enabled = !isCheckingUpdate,
            loading = isCheckingUpdate,
            onClick = onCheckUpdate
        )

        SettingsGroupLabel(title = "账户操作")
        SettingsOperationRow(
            icon = Icons.AutoMirrored.Outlined.Logout,
            title = if (isLoggingOut) "正在退出登录…" else "退出登录",
            subtitle = "结束当前设备的登录会话",
            enabled = !isDeletingAccount && !isLoggingOut,
            loading = isLoggingOut,
            onClick = onLogout
        )
        SettingsOperationRow(
            icon = Icons.Outlined.Delete,
            title = if (isDeletingAccount) "正在注销账户…" else "注销账户并清除数据后退出",
            subtitle = "此操作不可恢复",
            enabled = canStartDeleteAccount && !isLoggingOut,
            loading = isDeletingAccount,
            danger = true,
            onClick = onDeleteAccount
        )
    }
}

@Composable
internal fun OfflineAccountSettingsOverviewContent(
    onSwitchToOnline: () -> Unit,
    onAbout: () -> Unit,
    isCheckingUpdate: Boolean,
    onCheckUpdate: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupLabel(title = "账户", first = true)
        SettingsSummaryRow(
            icon = Icons.Outlined.Person,
            title = "离线用户",
            subtitle = "仅使用本地功能"
        )

        SettingsGroupLabel(title = "帮助与支持")
        SettingsLinkRow(
            icon = Icons.Outlined.Info,
            title = "关于",
            subtitle = "应用版本、官网与反馈方式",
            onClick = onAbout
        )
        SettingsOperationRow(
            icon = Icons.Filled.Refresh,
            title = if (isCheckingUpdate) "正在检查更新…" else "检查更新",
            subtitle = "检查并打开最新版本下载链接",
            enabled = !isCheckingUpdate,
            loading = isCheckingUpdate,
            onClick = onCheckUpdate
        )

        SettingsGroupLabel(title = "账户操作")
        SettingsOperationRow(
            icon = Icons.Outlined.Sync,
            title = "切换到在线登录",
            subtitle = "登录账户以同步账户和流量信息",
            enabled = true,
            loading = false,
            onClick = onSwitchToOnline
        )
    }
}

@Composable
internal fun AccountSettingsLoadingContent(
    title: String = "账户信息同步中…",
    subtitle: String = "正在读取账户状态"
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp
        )
        Column(
            modifier = Modifier.padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
internal fun AccountInfoDetailContent(
    account: AccountInfo,
    isUpdatingNickname: Boolean,
    onEditNickname: () -> Unit
) {
    Column {
        SettingsListSectionHeader("基本资料")
        SettingsListRow(
            icon = Icons.Outlined.Person,
            title = "昵称",
            subtitle = account.nickname.displayOrUnknown(),
            onClick = onEditNickname.takeIf { account.accountType != "banned" && !isUpdatingNickname }
        )
        SettingsListRow(
            icon = Icons.Outlined.VerifiedUser,
            title = "账户状态",
            subtitle = accountStatusText(account)
        )
        SettingsListRow(
            icon = Icons.Outlined.Badge,
            title = "UID",
            subtitle = account.uid,
            subtitleMaxLines = 3
        )
        SettingsListRow(
            icon = Icons.Outlined.Email,
            title = "邮箱",
            subtitle = account.email.displayOrUnknown(),
            subtitleMaxLines = 3
        )
    }
}

@Composable
internal fun VipDetailContent(
    account: AccountInfo,
    vipCode: String,
    isActivatingVip: Boolean,
    canActivateVip: Boolean,
    onVipCodeChange: (String) -> Unit,
    onActivate: () -> Unit
) {
    var showEditor by rememberSaveable(account.uid) { mutableStateOf(false) }
    val canEditCode = account.accountType != "banned" && !isActivatingVip
    Column {
        SettingsListSectionHeader("会员信息")
        SettingsListRow(
            icon = Icons.Outlined.WorkspacePremium,
            title = "会员状态",
            subtitle = if (account.vipActive) "VIP 已开通" else "VIP 未开通"
        )
        SettingsListRow(
            icon = Icons.Outlined.DateRange,
            title = "有效期至",
            subtitle = formattedAccountTimestamp(account.vipExpiresAt) ?: "暂无有效期"
        )
        SettingsListSectionHeader("激活与续期")
        SettingsListRow(
            icon = Icons.Outlined.VpnKey,
            title = "VIP 卡密",
            subtitle = if (isActivatingVip) "激活中…" else "激活或续期 VIP 会员",
            onClick = if (canEditCode) ({ showEditor = true }) else null,
            trailingContent = if (isActivatingVip) {
                {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            } else null
        )
    }
    if (showEditor) {
        AppAlertDialog(
            onDismissRequest = { showEditor = false },
            title = { Text("兑换 VIP 卡密") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "兑换卡密会在当前有效期后继续增加 VIP 时长。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = vipCode,
                        onValueChange = onVipCodeChange,
                        label = { Text("VIP 卡密") },
                        singleLine = true,
                        enabled = canEditCode,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                DialogAction(
                    enabled = canActivateVip,
                    onClick = {
                        showEditor = false
                        onActivate()
                    }
                ) { Text("激活") }
            },
            dismissButton = {
                DialogAction(onClick = { showEditor = false }) { Text("取消") }
            }
        )
    }
}

@Composable
internal fun TrafficDetailContent(account: AccountInfo) {
    val traffic = account.traffic ?: AccountTrafficInfo()
    val hasReported = hasReportedTraffic(traffic)
    Column {
        SettingsListSectionHeader("流量统计")
        TrafficDetailRow("今日流量", traffic.today, hasReported)
        TrafficDetailRow("本月流量", traffic.month, hasReported)
        TrafficDetailRow("累计流量", traffic.total, hasReported)
        SettingsListRow(
            icon = Icons.Outlined.Update,
            title = "更新时间",
            subtitle = TrafficUsageFormatter.formatTimestamp(traffic.lastReportAt)
        )
    }
}

@Composable
internal fun AccountDeviceListContent(
    state: AccountDevicesState,
    onRetry: () -> Unit,
    onOpenDevice: (AccountDeviceInfo) -> Unit,
    onRevokeDevice: (Long) -> Unit = {},
    onRevokeOthers: () -> Unit = {}
) {
    var pendingRevokeDeviceId by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirmRevokeOthers by rememberSaveable { mutableStateOf(false) }
    when {
        state.isLoading -> AccountSettingsLoadingContent(
            title = "已登录设备加载中…",
            subtitle = "正在读取当前账户设备"
        )
        state.error != null || !state.isLoaded -> AccountDeviceLoadErrorContent(state.error, onRetry)
        else -> {
            val current = state.devices.firstOrNull { it.isCurrentDevice }
            val others = state.devices.filterNot { it.isCurrentDevice }
            Column {
                val quota = state.quota
                SettingsListRow(
                    icon = Icons.Outlined.VerifiedUser,
                    title = "登录设备额度",
                    subtitle = when {
                        quota == null -> "当前 ${state.devices.size} 台设备"
                        quota.maxDevices == null -> "当前 ${quota.currentDevices} 台有效登录设备 · 不限制数量"
                        else -> "当前 ${quota.currentDevices} / ${quota.maxDevices} 台有效登录设备"
                    }
                )
                SettingsListSectionHeader("当前设备")
                if (current != null) {
                    AccountDeviceRow(current, onOpenDevice, state.isMutating, {})
                } else {
                    SettingsListRow(
                        icon = Icons.Outlined.Info,
                        title = "当前设备信息不可用",
                        subtitle = "请重新加载设备列表",
                        onClick = onRetry
                    )
                }
                if (others.isNotEmpty()) {
                    SettingsListSectionHeader("其他设备")
                    others.forEach { device ->
                        AccountDeviceRow(device, onOpenDevice, state.isMutating) {
                            pendingRevokeDeviceId = device.id
                        }
                    }
                    SettingsOperationRow(
                        icon = Icons.AutoMirrored.Outlined.Logout,
                        title = "退出所有其他设备",
                        subtitle = "撤销其他设备的登录会话",
                        enabled = !state.isMutating,
                        loading = state.isMutating,
                        danger = true,
                        onClick = { confirmRevokeOthers = true }
                    )
                }
            }
        }
    }
    pendingRevokeDeviceId?.let { deviceId ->
        AppAlertDialog(
            onDismissRequest = { pendingRevokeDeviceId = null },
            title = { Text("退出这台设备？") },
            text = { Text("该设备的登录会话将被撤销，下次访问时需要重新登录。") },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    enabled = !state.isMutating,
                    onClick = {
                        pendingRevokeDeviceId = null
                        onRevokeDevice(deviceId)
                    }
                ) { Text("退出设备") }
            },
            dismissButton = {
                DialogAction(onClick = { pendingRevokeDeviceId = null }) { Text("取消") }
            }
        )
    }
    if (confirmRevokeOthers) {
        AppAlertDialog(
            onDismissRequest = { confirmRevokeOthers = false },
            title = { Text("退出所有其他设备？") },
            text = { Text("所有其他设备都需要重新登录。本操作不会立即切断已有 VPN 连接。") },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    enabled = !state.isMutating,
                    onClick = {
                        confirmRevokeOthers = false
                        onRevokeOthers()
                    }
                ) { Text("确认退出") }
            },
            dismissButton = {
                DialogAction(onClick = { confirmRevokeOthers = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun AccountDeviceRow(
    device: AccountDeviceInfo,
    onOpenDevice: (AccountDeviceInfo) -> Unit,
    isMutating: Boolean,
    onRevoke: () -> Unit
) {
    val androidVersion = device.androidVersion.displayOrUnknown()
    SettingsListRow(
        icon = Icons.Outlined.PhoneAndroid,
        title = "${device.brand.displayOrUnknown()} · ${device.model.displayOrUnknown()}",
        subtitle = if (device.isCurrentDevice) "$androidVersion · 本机" else androidVersion,
        onClick = { onOpenDevice(device) },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                formattedAccountTimestamp(device.loginAt)?.let {
                    Text("登录 $it", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                formattedAccountTimestamp(device.lastActiveAt)?.let {
                    Text("活跃 $it", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                }
                if (!device.isCurrentDevice) {
                    TextButton(enabled = !isMutating, onClick = onRevoke) { Text("退出") }
                }
            }
        }
    )
}

@Composable
internal fun AccountDeviceDetailUnavailableContent(
    state: AccountDevicesState,
    onRetry: () -> Unit
) {
    when {
        state.isLoading -> AccountSettingsLoadingContent(
            title = "设备信息加载中…",
            subtitle = "正在确认设备归属"
        )
        state.error != null || !state.isLoaded -> AccountDeviceLoadErrorContent(state.error, onRetry)
        else -> SettingsListRow(
            icon = Icons.Outlined.Info,
            title = "设备信息不可用",
            subtitle = "该设备已不属于当前账户或已解除绑定"
        )
    }
}

@Composable
internal fun AccountDevicesUnavailableContent(message: String) {
    SettingsListRow(
        icon = Icons.Outlined.Info,
        title = "无法查看已登录设备",
        subtitle = message
    )
}

@Composable
private fun AccountDeviceLoadErrorContent(error: AccountDevicesError?, onRetry: () -> Unit) {
    SettingsListRow(
        icon = Icons.Outlined.Info,
        title = if (error == null) "设备列表尚未加载" else "设备列表加载失败",
        subtitle = when (error) {
            null -> "重试以读取当前账户的设备"
            AccountDevicesError.TIMEOUT -> "请求设备列表超时，请重试"
            AccountDevicesError.NETWORK -> "暂时无法连接服务，请检查网络后重试"
            AccountDevicesError.SESSION_REQUIRED -> "登录会话已失效，请重新登录"
            AccountDevicesError.ACCESS_DENIED -> "当前账户或设备无权查看设备列表"
            AccountDevicesError.INVALID_RESPONSE -> "服务返回的设备列表格式异常，请重试"
            AccountDevicesError.CURRENT_DEVICE_MISSING -> "服务返回的列表缺少当前设备，请重试"
            AccountDevicesError.REQUEST_FAILED -> "服务暂时无法返回设备列表，请重试"
        },
        trailingContent = {
            TextButton(onClick = onRetry) { Text("重试") }
        }
    )
}

@Composable
internal fun ClientInfoDetailContent(device: AccountDeviceInfo) {
    Column {
        SettingsListSectionHeader("设备")
        SettingsListRow(
            icon = Icons.Outlined.PhoneAndroid,
            title = "设备厂商",
            subtitle = device.brand.displayOrUnknown()
        )
        SettingsListRow(
            icon = Icons.Outlined.PhoneAndroid,
            title = "设备型号",
            subtitle = device.model.displayOrUnknown()
        )
        SettingsListSectionHeader("版本")
        SettingsListRow(
            icon = Icons.Outlined.Memory,
            title = "Android 版本",
            subtitle = device.androidVersion.displayOrUnknown()
        )
        SettingsListRow(
            icon = Icons.Outlined.Memory,
            title = "Android SDK",
            subtitle = device.androidSdk.takeIf { it > 0 }?.toString() ?: "未登记"
        )
        SettingsListRow(
            icon = Icons.Outlined.Info,
            title = "App 版本",
            subtitle = device.appVersion.displayOrUnknown()
        )
    }
}

@Composable
private fun SettingsLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = (iconTint ?: MaterialTheme.colorScheme.onSurfaceVariant)
                .copy(alpha = if (enabled) 1f else 0.5f),
            modifier = Modifier.size(24.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.55f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.65f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f),
            modifier = Modifier.size(21.dp)
        )
    }
}

@Composable
private fun SettingsSummaryRow(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun SettingsGroupLabel(title: String, first: Boolean = false) {
    Text(
        text = title,
        modifier = Modifier.padding(
            start = 24.dp,
            top = if (first) 2.dp else 20.dp,
            bottom = 4.dp
        ),
        color = MaterialTheme.colorScheme.primary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun SettingsOperationRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    loading: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = tint.copy(alpha = if (enabled) 1f else 0.48f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.55f),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = tint)
        } else {
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(21.dp)
            )
        }
    }
}

@Composable
private fun TrafficDetailRow(
    label: String,
    period: AccountTrafficPeriod,
    hasReported: Boolean
) {
    val summary = if (hasReported) {
        val total = TrafficUsageFormatter.formatBytes(period.displayTotalBytes())
        val upload = TrafficUsageFormatter.formatBytes(period.uploadBytes.coerceAtLeast(0L))
        val download = TrafficUsageFormatter.formatBytes(period.downloadBytes.coerceAtLeast(0L))
        "$total\n上行 $upload · 下行 $download"
    } else {
        "暂无统计"
    }
    SettingsListRow(
        icon = Icons.Outlined.BarChart,
        title = label,
        subtitle = summary,
        subtitleMaxLines = 3
    )
}

private fun vipSummary(account: AccountInfo): String {
    val expiry = formattedAccountTimestamp(account.vipExpiresAt)
    return when {
        account.vipActive && expiry != null -> "VIP 已开通 · ${expiry.substringBefore(' ')} 到期"
        account.vipActive -> "VIP 已开通"
        expiry != null -> "VIP 已过期 · ${expiry.substringBefore(' ')}"
        else -> "未开通"
    }
}

private fun trafficSummary(traffic: AccountTrafficInfo?): String {
    if (!hasReportedTraffic(traffic)) return "暂无统计"
    val data = traffic ?: return "暂无统计"
    return "今日 ${TrafficUsageFormatter.formatBytes(data.today.displayTotalBytes())} · 本月 ${TrafficUsageFormatter.formatBytes(data.month.displayTotalBytes())}"
}

private fun hasReportedTraffic(traffic: AccountTrafficInfo?): Boolean =
    traffic?.let {
        !it.lastReportAt.isNullOrBlank() ||
            it.today.hasUsage() || it.month.hasUsage() || it.total.hasUsage()
    } == true

private fun AccountTrafficPeriod.hasUsage(): Boolean =
    uploadBytes > 0L || downloadBytes > 0L || totalBytes > 0L

private fun AccountTrafficPeriod.displayTotalBytes(): Long {
    val upload = uploadBytes.coerceAtLeast(0L)
    val download = downloadBytes.coerceAtLeast(0L)
    val calculatedTotal = if (upload > Long.MAX_VALUE - download) Long.MAX_VALUE else upload + download
    return totalBytes.coerceAtLeast(calculatedTotal)
}

private fun accountDisplayName(account: AccountInfo): String =
    account.nickname.trim().takeIf { it.isNotBlank() && it != "用户" }
        ?: "用户${account.uid.takeLast(6).uppercase()}"

private fun accountSummaryText(account: AccountInfo): String = when {
    account.deviceBlocked || account.accountType == "banned" -> "被封禁用户"
    else -> "已登录"
}

private fun accountStatusText(account: AccountInfo): String =
    if (account.deviceBlocked || account.accountType == "banned") "被封禁" else "正常"

private fun formattedAccountTimestamp(value: String?): String? = value
    ?.replace('T', ' ')
    ?.substringBefore('+')
    ?.take(19)
    ?.takeIf { it.isNotBlank() }

private fun String.displayOrUnknown(): String = trim().ifBlank { "未登记" }
