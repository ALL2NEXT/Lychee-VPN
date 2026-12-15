package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.IpAddressFamily
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun NetworkSettingsScreen(
    serviceRequestTimeoutFlow: StateFlow<Long>,
    onServiceRequestTimeoutChanged: (Long) -> Unit,
    ipFamilySettingsFlow: StateFlow<IpFamilyRoutingSettings>,
    onIpFamilyEnabled: (IpAddressFamily, Boolean) -> Unit,
    onPreferredIpFamilyChanged: (IpAddressFamily) -> Unit,
    hysteriaBandwidthContent: @Composable () -> Unit,
    onBack: () -> Unit
) {
    val serviceRequestTimeoutMs by serviceRequestTimeoutFlow.collectAsStateWithLifecycle()

    AppScreenScaffold(
        title = "网络设置",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            RoutingConnectionSettings(
                ipFamilySettingsFlow = ipFamilySettingsFlow,
                onIpFamilyEnabled = onIpFamilyEnabled,
                onPreferredIpFamilyChanged = onPreferredIpFamilyChanged
            )

            SettingsListSectionHeader("Hysteria 带宽")
            hysteriaBandwidthContent()

            SettingsListSectionHeader("服务请求")
            ServiceRequestTimeoutRow(
                timeoutMs = serviceRequestTimeoutMs,
                onSave = onServiceRequestTimeoutChanged
            )
        }
    }
}

@Composable
private fun ServiceRequestTimeoutRow(
    timeoutMs: Long,
    onSave: (Long) -> Unit
) {
    var editing by rememberSaveable { mutableStateOf(false) }

    SettingsListRow(
        icon = Icons.Outlined.Settings,
        title = "请求超时",
        subtitle = "${timeoutMs / 1000L} 秒 · 范围 5–60 秒 · 默认 25 秒",
        onClick = { editing = true }
    )

    if (editing) {
        ServiceRequestTimeoutDialog(
            timeoutMs = timeoutMs,
            onDismiss = { editing = false },
            onSave = onSave
        )
    }
}

@Composable
private fun ServiceRequestTimeoutDialog(
    timeoutMs: Long,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    var input by rememberSaveable(timeoutMs) {
        mutableStateOf((timeoutMs / 1000L).toString())
    }
    val seconds = input.toLongOrNull()?.takeIf { it in 5L..60L }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("服务请求超时") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "设置请求后台接口和订阅源的最长等待时间。范围 5–60 秒，默认 25 秒。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { value -> input = value.filter(Char::isDigit).take(2) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("超时时间（秒）") },
                    isError = seconds == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            DialogAction(
                enabled = seconds != null && seconds * 1000L != timeoutMs,
                onClick = { seconds?.let { onSave(it * 1000L) }; onDismiss() }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            DialogAction(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
