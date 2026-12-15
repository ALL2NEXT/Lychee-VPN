package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountLoginChallenge
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction

@Composable
internal fun LoginDeviceSelectionScreen(
    challenge: AccountLoginChallenge,
    isBusy: Boolean,
    onConfirm: (List<Long>) -> Unit,
    onCancel: () -> Unit
) {
    var selectedIds by remember(challenge.challengeToken) { mutableStateOf(emptySet<Long>()) }
    var showConfirmation by remember { mutableStateOf(false) }
    val required = challenge.quota.requiredSignOutCount.coerceAtLeast(0)
    val maxDevices = challenge.quota.maxDevices?.let { "$it 台" } ?: "不限制"
    val devices = challenge.devices.filter { !it.isCurrentDevice }
    val availableIds = devices.map { it.id }.toSet()
    val validSelectedIds = retainAvailableDeviceSelections(selectedIds, availableIds)
    LaunchedEffect(challenge.challengeToken, availableIds) {
        selectedIds = retainAvailableDeviceSelections(selectedIds, availableIds)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("登录设备已达上限", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "当前有 ${challenge.quota.currentDevices} 台有效登录设备，额度为 $maxDevices。请选择至少 $required 台旧设备退出后继续登录。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp
        )
        Text(
            "登录选择凭证 5 分钟内有效。继续后，所选设备的登录会话将被撤销；VPN 连接不会因此保证立即中断。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
        )
        devices.forEach { device ->
            LoginDeviceChoiceRow(
                device = device,
                selected = device.id in validSelectedIds,
                enabled = !isBusy,
                onClick = {
                    selectedIds = if (device.id in validSelectedIds) {
                        validSelectedIds - device.id
                    } else {
                        validSelectedIds + device.id
                    }
                }
            )
        }
        Text(
            "已选择 ${validSelectedIds.size} 台 · 至少需要 $required 台",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp
        )
        TextButton(
            enabled = !isBusy && validSelectedIds.size >= required,
            onClick = { showConfirmation = true }
        ) { Text(if (isBusy) "正在登录…" else "退出所选设备并登录") }
        TextButton(enabled = !isBusy, onClick = onCancel) { Text("取消并返回登录") }
    }

    if (showConfirmation) {
        AppAlertDialog(
            onDismissRequest = { showConfirmation = false },
            title = { Text("确认退出所选设备？") },
            text = {
                Text("所选设备将需要重新登录。本操作只撤销登录会话，不会删除账户或设备历史记录。")
            },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    enabled = !isBusy,
                    onClick = {
                        showConfirmation = false
                        onConfirm(validSelectedIds.toList().sorted())
                    }
                ) { Text("确认并登录") }
            },
            dismissButton = {
                DialogAction(onClick = { showConfirmation = false }) { Text("再检查一下") }
            }
        )
    }
}

internal fun retainAvailableDeviceSelections(selectedIds: Set<Long>, availableIds: Set<Long>): Set<Long> =
    selectedIds.intersect(availableIds)

@Composable
private fun LoginDeviceChoiceRow(
    device: AccountDeviceInfo,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val name = listOf(device.brand, device.model).filter { it.isNotBlank() }.joinToString(" ")
        .ifBlank { "未知设备" }
    val activeAt = device.lastActiveAt.replace('T', ' ').substringBefore('Z')
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = selected, onCheckedChange = { onClick() }, enabled = enabled)
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text(name, fontWeight = FontWeight.Medium)
            Text(
                listOf(device.androidVersion, device.appVersion, "最近活跃 $activeAt")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
    }
}
