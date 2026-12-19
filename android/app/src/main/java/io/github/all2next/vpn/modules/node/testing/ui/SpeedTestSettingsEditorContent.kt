package io.github.all2next.vpn.modules.node.testing.ui

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import androidx.compose.material3.Checkbox
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.UrlTestTargets
import io.github.all2next.vpn.shared.model.UnlockTestCatalog
import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import kotlin.math.roundToLong

@Composable
internal fun SpeedTestSettingsEditorContent(
    settings: SpeedTestSettings,
    stage: SpeedTestStage,
    modifier: Modifier = Modifier,
    onSettingsChange: (SpeedTestSettings) -> Unit
) {
    var draftSettings by remember(settings) { mutableStateOf(settings) }
    fun persistSettings(update: (SpeedTestSettings) -> SpeedTestSettings) {
        // 每次有效改动立即保存，未完成的数字输入暂存在编辑态。
        val updatedSettings = update(draftSettings)
        draftSettings = updatedSettings
        onSettingsChange(updatedSettings)
    }

    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SettingsListSectionHeader("测试参数")
        when (stage) {
            SpeedTestStage.TCPING, SpeedTestStage.PACKET_LOSS -> {
                SettingsListSectionHeader("TCPing · 仅检测适用的传输协议")
                SliderInput("超时", settings.tcpingTimeoutMs, TestLimits.tcpingTimeout) { value ->
                    persistSettings { it.copy(tcpingTimeoutMs = value) }
                }
                ConcurrencyInput("并发", settings.tcpingConcurrency, TestLimits.tcpingConcurrency) { value ->
                    persistSettings { it.copy(tcpingConcurrency = value) }
                }
                SettingsListSectionHeader("入口丢包 · ICMP 无响应不代表线路不可用")
                RangeInput("检测次数", settings.packetLossCount, TestLimits.packetLossCount) { value ->
                    persistSettings { it.copy(packetLossCount = value) }
                }
                SliderInput("发包间隔", settings.packetLossIntervalMs.toLong(), TestLimits.lossInterval) { value ->
                    persistSettings { it.copy(packetLossIntervalMs = value.toInt()) }
                }
                SliderInput("单包超时", settings.packetLossTimeoutMs.toLong(), TestLimits.lossTimeout) { value ->
                    persistSettings { it.copy(packetLossTimeoutMs = value.toInt()) }
                }
                RangeInput("数据包大小 (B)", settings.packetLossPayloadBytes, TestLimits.packetLossPayloadBytes) { value ->
                    persistSettings { it.copy(packetLossPayloadBytes = value) }
                }
                ConcurrencyInput("并发服务器数", settings.packetLossConcurrency, TestLimits.packetLossConcurrency) { value ->
                    persistSettings { it.copy(packetLossConcurrency = value) }
                }
            }
            SpeedTestStage.URL_TEST -> {
                Text("预热后连续请求 ${io.github.all2next.vpn.modules.node.testing.latency.UrlTestSamplePolicy.COUNT} 次，统计 204 延迟中位数和抖动。链路丢包为 HTTP 请求失败率，并非底层数据包丢包率。", Modifier.padding(16.dp))
                SliderInput("预热建连超时", settings.urlTestWarmupTimeoutMs, TestLimits.urlWarmup) { value ->
                    persistSettings { it.copy(urlTestWarmupTimeoutMs = value) }
                }
                SliderInput("延迟测量超时", settings.urlTestMeasurementTimeoutMs, TestLimits.urlMeasurement) { value ->
                    persistSettings { it.copy(urlTestMeasurementTimeoutMs = value) }
                }
                ConcurrencyInput("并发", settings.urlTestConcurrency, TestLimits.urlTestConcurrency) { value ->
                    persistSettings { it.copy(urlTestConcurrency = value) }
                }
                SettingsListSectionHeader("测试地址")
                TestValueRow("204 URL 地址", settings.urlTestUrl, UrlTestTargets::normalize) { value ->
                    persistSettings { it.copy(urlTestUrl = value) }
                }
                TestValueRow("备用 204 URL（可留空）", settings.urlTestBackupUrl, UrlTestTargets::normalizeOptional) { value ->
                    persistSettings { it.copy(urlTestBackupUrl = value) }
                }
            }
            SpeedTestStage.BANDWIDTH -> {
                SliderInput("测速时长", settings.bandwidthTestDurationMs, TestLimits.bandwidthDuration) { value ->
                    persistSettings { it.copy(bandwidthTestDurationMs = value) }
                }
                ConcurrencyInput("并发", settings.bandwidthTestConcurrency, TestLimits.bandwidthTestConcurrency) { value ->
                    persistSettings { it.copy(bandwidthTestConcurrency = value) }
                }
                SettingsListSectionHeader("测试地址")
                TestValueRow("带宽下载地址", settings.bandwidthTestUrl, BandwidthTestTargets::normalize) { value ->
                    persistSettings { it.copy(bandwidthTestUrl = value) }
                }
            }
            SpeedTestStage.IP_QUALITY -> {
                ConcurrencyInput("节点并发", settings.unlockTestConcurrency, TestLimits.unlockTestConcurrency) { value ->
                    persistSettings { it.copy(unlockTestConcurrency = value) }
                }
                ConcurrencyInput("服务请求并发", settings.unlockTestRequestConcurrency, TestLimits.unlockTestRequestConcurrency) { value ->
                    persistSettings { it.copy(unlockTestRequestConcurrency = value) }
                }
                UnlockTestCatalog.definitions.forEach { definition ->
                    val checked = definition.id in settings.unlockTestIds
                    SettingsListRow(
                        title = definition.name, subtitle = "",
                        leadingContent = {
                            Image(painterResource(unlockTestIconResource(definition.id)), contentDescription = null)
                        },
                        onClick = {
                            persistSettings {
                                it.copy(unlockTestIds = if (checked) it.unlockTestIds - definition.id
                                    else it.unlockTestIds + definition.id)
                            }
                        },
                        trailingContent = { Checkbox(checked = checked, onCheckedChange = null) }
                    )
                }
            }
        }
    }
}

internal fun SpeedTestStage.settingsIcon(): ImageVector = when (this) {
    SpeedTestStage.TCPING -> Icons.Outlined.Wifi
    SpeedTestStage.URL_TEST -> Icons.Outlined.Public
    SpeedTestStage.PACKET_LOSS -> Icons.Outlined.SignalCellularAlt
    SpeedTestStage.BANDWIDTH -> Icons.Outlined.Speed
    SpeedTestStage.IP_QUALITY -> Icons.Outlined.PlayArrow
}

@Composable
private fun ConcurrencyInput(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    SliderInput(label, value.toLong(), range.first.toLong()..range.last.toLong(), unit = "") { onChange(it.toInt()) }
}

@Composable
internal fun SliderInput(
    label: String,
    value: Long,
    range: LongProgression,
    unit: String = " ms",
    onChange: (Long) -> Unit
) {
    val hint = "${range.first}–${range.last}"
    var editing by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            TextButton(onClick = { editing = true }) {
                Text("${preview ?: value}$unit", fontWeight = FontWeight.SemiBold)
            }
        }
        Slider(
            value = (preview ?: value).coerceIn(range.first, range.last).toFloat(),
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = if (range.last <= 32) range.last.toInt() - 2 else 0,
            onValueChange = { raw -> preview = range.snap(raw.roundToLong()) },
            onValueChangeFinished = {
                preview?.let {
                    if (it != value) onChange(it)
                }
                preview = null
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
        )
    }
    if (editing) {
        val focus = remember { FocusRequester() }
        var input by remember {
            val digits = value.toString()
            mutableStateOf(TextFieldValue(digits, TextRange(0, digits.length)))
        }
        val number = input.text.toLongOrNull()?.takeIf { it == range.snap(it) }
        AppAlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { if (it.text.all(Char::isDigit)) input = it },
                    label = { Text("$hint$unit") },
                    supportingText = if (number == null && range.step > 1) {
                        { Text("步长 ${range.step}$unit") }
                    } else null,
                    isError = number == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                )
                LaunchedEffect(focus) { focus.requestFocus() }
            },
            dismissButton = {
                DialogAction(onClick = { editing = false }) { Text("取消") }
            },
            confirmButton = {
                DialogAction(enabled = number != null, onClick = {
                    if (number != null && number != value) onChange(number)
                    editing = false
                }) { Text("确定") }
            }
        )
    }
}

@Composable
private fun RangeInput(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    TestValueRow(
        title = label,
        value = value.toString(),
        normalize = { it.toIntOrNull()?.takeIf { number -> number in range }?.toString() },
        range = range
    ) { onChange(it.toInt()) }
}

@Composable
private fun TestValueRow(
    title: String,
    value: String,
    normalize: (String) -> String?,
    range: IntRange? = null,
    onSave: (String) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    SettingsListRow(
        icon = if (range == null) Icons.Outlined.Link else Icons.Outlined.Tune,
        title = title, subtitle = value.ifBlank { "未设置" },
        onClick = { editing = true }
    )
    if (editing) {
        var input by remember { mutableStateOf(value) }
        val normalized = normalize(input)
        AppAlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(if (range == null) "URL" else "${range.first}–${range.last}") },
                    isError = normalized == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = if (range == null) KeyboardType.Uri else KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = { DialogAction(onClick = { editing = false }) { Text("取消") } },
            confirmButton = {
                DialogAction(enabled = normalized != null, onClick = {
                    if (normalized != null && normalized != value) onSave(normalized)
                    editing = false
                }) { Text("确定") }
            }
        )
    }
}
