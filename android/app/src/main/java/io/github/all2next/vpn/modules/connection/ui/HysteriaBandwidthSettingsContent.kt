package io.github.all2next.vpn.modules.connection.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Speed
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
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import kotlinx.coroutines.flow.StateFlow

private enum class HysteriaBandwidthField {
    UPLOAD,
    DOWNLOAD
}

@Composable
internal fun HysteriaBandwidthSettingsContent(
    enabledFlow: StateFlow<Boolean>,
    uploadMbpsFlow: StateFlow<Int>,
    downloadMbpsFlow: StateFlow<Int>,
    isAdaptingFlow: StateFlow<Boolean>,
    onEnabledChange: (Boolean) -> Unit,
    onUploadMbpsChange: (Int) -> Unit,
    onDownloadMbpsChange: (Int) -> Unit,
    onAdapt: () -> Unit
) {
    val enabled by enabledFlow.collectAsStateWithLifecycle()
    val uploadMbps by uploadMbpsFlow.collectAsStateWithLifecycle()
    val downloadMbps by downloadMbpsFlow.collectAsStateWithLifecycle()
    val isAdapting by isAdaptingFlow.collectAsStateWithLifecycle()
    var editingField by rememberSaveable { mutableStateOf<HysteriaBandwidthField?>(null) }

    SettingsListSwitchRow(
        icon = Icons.Outlined.FlashOn,
        title = "启用带宽配置",
        subtitle = "仅影响 Hysteria2 出站",
        checked = enabled,
        onCheckedChange = onEnabledChange
    )
    SettingsListRow(
        icon = Icons.Outlined.Speed,
        title = "上传带宽",
        subtitle = "$uploadMbps Mbps",
        onClick = if (enabled) ({ editingField = HysteriaBandwidthField.UPLOAD }) else null
    )
    SettingsListRow(
        icon = Icons.Outlined.Speed,
        title = "下载带宽",
        subtitle = "$downloadMbps Mbps",
        onClick = if (enabled) ({ editingField = HysteriaBandwidthField.DOWNLOAD }) else null
    )
    SettingsListRow(
        icon = Icons.Outlined.FlashOn,
        title = "自适应带宽",
        subtitle = if (isAdapting) "正在测算当前网络带宽…" else "根据当前网络测算并应用上下行带宽",
        onClick = if (enabled && !isAdapting) onAdapt else null
    )

    editingField?.let { field ->
        val value = if (field == HysteriaBandwidthField.UPLOAD) uploadMbps else downloadMbps
        HysteriaBandwidthEditDialog(
            field = field,
            currentMbps = value,
            onDismiss = { editingField = null },
            onSave = { newValue ->
                if (field == HysteriaBandwidthField.UPLOAD) {
                    onUploadMbpsChange(newValue)
                } else {
                    onDownloadMbpsChange(newValue)
                }
                editingField = null
            }
        )
    }
}

@Composable
private fun HysteriaBandwidthEditDialog(
    field: HysteriaBandwidthField,
    currentMbps: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    var input by rememberSaveable(field, currentMbps) { mutableStateOf(currentMbps.toString()) }
    val validValue = input.toIntOrNull()?.takeIf { it in 0..100_000 }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (field == HysteriaBandwidthField.UPLOAD) "上传带宽" else "下载带宽")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter(Char::isDigit) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("带宽（Mbps）") },
                    supportingText = { Text("范围：0–100000 Mbps") },
                    isError = validValue == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Text(
                    text = "该值用于 Hysteria2 出站；自适应测算也会更新此数值。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = validValue != null,
                onClick = { validValue?.let(onSave) }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
