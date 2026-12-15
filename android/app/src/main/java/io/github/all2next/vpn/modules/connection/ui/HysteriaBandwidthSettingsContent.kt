package io.github.all2next.vpn.modules.connection.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

private const val MIN_HYSTERIA_BANDWIDTH_MBPS = 1
private const val MAX_HYSTERIA_BANDWIDTH_MBPS = 1_000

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
    var showParameters by rememberSaveable { mutableStateOf(false) }

    SettingsListSwitchRow(
        icon = Icons.Outlined.FlashOn,
        title = "启用带宽配置",
        subtitle = "仅影响 Hysteria2 出站",
        checked = enabled,
        onCheckedChange = onEnabledChange
    )
    SettingsListRow(
        icon = Icons.Outlined.Speed,
        title = "参数设置",
        subtitle = if (enabled) {
            "上行 $uploadMbps Mbps · 下行 $downloadMbps Mbps"
        } else {
            "启用带宽配置后设置上下行带宽"
        },
        onClick = if (enabled) ({ showParameters = true }) else null
    )

    if (showParameters && enabled) {
        HysteriaBandwidthParametersDialog(
            uploadMbps = uploadMbps,
            downloadMbps = downloadMbps,
            isAdapting = isAdapting,
            onDismiss = { showParameters = false },
            onSave = { upload, download ->
                onUploadMbpsChange(upload)
                onDownloadMbpsChange(download)
                showParameters = false
            },
            onAdapt = onAdapt
        )
    }
}

@Composable
private fun HysteriaBandwidthParametersDialog(
    uploadMbps: Int,
    downloadMbps: Int,
    isAdapting: Boolean,
    onDismiss: () -> Unit,
    onSave: (uploadMbps: Int, downloadMbps: Int) -> Unit,
    onAdapt: () -> Unit
) {
    val initialUpload = uploadMbps.coerceIn(
        MIN_HYSTERIA_BANDWIDTH_MBPS,
        MAX_HYSTERIA_BANDWIDTH_MBPS
    )
    val initialDownload = downloadMbps.coerceIn(
        MIN_HYSTERIA_BANDWIDTH_MBPS,
        MAX_HYSTERIA_BANDWIDTH_MBPS
    )
    var uploadInput by rememberSaveable(uploadMbps, downloadMbps) {
        mutableStateOf(initialUpload.toString())
    }
    var downloadInput by rememberSaveable(uploadMbps, downloadMbps) {
        mutableStateOf(initialDownload.toString())
    }
    var uploadSliderValue by rememberSaveable(uploadMbps, downloadMbps) {
        mutableIntStateOf(initialUpload)
    }
    var downloadSliderValue by rememberSaveable(uploadMbps, downloadMbps) {
        mutableIntStateOf(initialDownload)
    }

    LaunchedEffect(uploadMbps, downloadMbps, isAdapting) {
        if (!isAdapting) {
            val clampedUpload = uploadMbps.coerceIn(
                MIN_HYSTERIA_BANDWIDTH_MBPS,
                MAX_HYSTERIA_BANDWIDTH_MBPS
            )
            val clampedDownload = downloadMbps.coerceIn(
                MIN_HYSTERIA_BANDWIDTH_MBPS,
                MAX_HYSTERIA_BANDWIDTH_MBPS
            )
            uploadInput = clampedUpload.toString()
            uploadSliderValue = clampedUpload
            downloadInput = clampedDownload.toString()
            downloadSliderValue = clampedDownload
        }
    }

    val validUpload = uploadInput.toIntOrNull()?.takeIf {
        it in MIN_HYSTERIA_BANDWIDTH_MBPS..MAX_HYSTERIA_BANDWIDTH_MBPS
    }
    val validDownload = downloadInput.toIntOrNull()?.takeIf {
        it in MIN_HYSTERIA_BANDWIDTH_MBPS..MAX_HYSTERIA_BANDWIDTH_MBPS
    }
    val hasChanges = validUpload != null && validDownload != null &&
        (validUpload != uploadMbps || validDownload != downloadMbps)

    AppAlertDialog(
        contentScrolls = true,
        onDismissRequest = onDismiss,
        title = { Text("参数设置") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "设置 Hysteria2 上下行带宽，范围为 1–1000 Mbps。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                BandwidthValueControl(
                    title = "上行带宽",
                    input = uploadInput,
                    sliderValue = uploadSliderValue,
                    enabled = !isAdapting,
                    onInputChange = { value ->
                        uploadInput = value.filter(Char::isDigit).take(4)
                        uploadInput.toIntOrNull()
                            ?.takeIf { it in MIN_HYSTERIA_BANDWIDTH_MBPS..MAX_HYSTERIA_BANDWIDTH_MBPS }
                            ?.let { uploadSliderValue = it }
                    },
                    onSliderChange = { value ->
                        uploadSliderValue = value
                        uploadInput = value.toString()
                    }
                )
                BandwidthValueControl(
                    title = "下行带宽",
                    input = downloadInput,
                    sliderValue = downloadSliderValue,
                    enabled = !isAdapting,
                    onInputChange = { value ->
                        downloadInput = value.filter(Char::isDigit).take(4)
                        downloadInput.toIntOrNull()
                            ?.takeIf { it in MIN_HYSTERIA_BANDWIDTH_MBPS..MAX_HYSTERIA_BANDWIDTH_MBPS }
                            ?.let { downloadSliderValue = it }
                    },
                    onSliderChange = { value ->
                        downloadSliderValue = value
                        downloadInput = value.toString()
                    }
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = onAdapt,
                        enabled = !isAdapting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isAdapting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            androidx.compose.material3.Icon(
                                imageVector = Icons.Outlined.FlashOn,
                                contentDescription = null
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isAdapting) "正在测算…" else "自适应带宽")
                    }
                    Text(
                        text = "根据当前网络测算并应用上下行带宽。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            DialogAction(
                enabled = hasChanges && !isAdapting,
                onClick = {
                    if (validUpload != null && validDownload != null) {
                        onSave(validUpload, validDownload)
                    }
                }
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

@Composable
private fun BandwidthValueControl(
    title: String,
    input: String,
    sliderValue: Int,
    enabled: Boolean,
    onInputChange: (String) -> Unit,
    onSliderChange: (Int) -> Unit
) {
    val validValue = input.toIntOrNull()
        ?.takeIf { it in MIN_HYSTERIA_BANDWIDTH_MBPS..MAX_HYSTERIA_BANDWIDTH_MBPS }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge
            )
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.width(124.dp),
                label = { Text("Mbps") },
                isError = validValue == null,
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        Slider(
            value = sliderValue.toFloat(),
            onValueChange = { onSliderChange(it.roundToInt().coerceIn(1, 1_000)) },
            valueRange = MIN_HYSTERIA_BANDWIDTH_MBPS.toFloat()
                ..MAX_HYSTERIA_BANDWIDTH_MBPS.toFloat(),
            enabled = enabled
        )
    }
}
