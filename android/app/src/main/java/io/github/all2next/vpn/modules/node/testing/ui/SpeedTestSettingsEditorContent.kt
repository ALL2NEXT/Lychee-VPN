package io.github.all2next.vpn.modules.node.testing.ui

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import androidx.compose.material3.Checkbox
import io.github.all2next.vpn.shared.ui.AppDropdownMenu
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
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
import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.isStageEnabled
import io.github.all2next.vpn.shared.model.selectionFor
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
            SpeedTestStage.TCPING -> {
                SliderInput("超时", settings.tcpingTimeoutMs, TestLimits.tcpingTimeout) { value ->
                    persistSettings { it.copy(tcpingTimeoutMs = value) }
                }
                ConcurrencyInput("并发", settings.tcpingConcurrency, TestLimits.tcpingConcurrency) { value ->
                    persistSettings { it.copy(tcpingConcurrency = value) }
                }
                DeleteTimeoutRow(settings.tcpingAutoDeleteTimeoutNodes) { checked ->
                    persistSettings { it.copy(tcpingAutoDeleteTimeoutNodes = checked) }
                }
            }
            SpeedTestStage.URL_TEST -> {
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
                DeleteTimeoutRow(settings.urlTestAutoDeleteTimeoutNodes) { checked ->
                    persistSettings { it.copy(urlTestAutoDeleteTimeoutNodes = checked) }
                }
            }
            SpeedTestStage.PACKET_LOSS -> {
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
                SettingsListSectionHeader("节点清理")
                SettingsListSwitchRow(
                    icon = Icons.Outlined.DeleteOutline, title = "自动删除低带宽节点",
                    subtitle = "",
                    checked = settings.bandwidthAutoDeleteLowSpeedNodes,
                    onCheckedChange = { checked ->
                        persistSettings { it.copy(bandwidthAutoDeleteLowSpeedNodes = checked) }
                    }
                )
                RangeInput("自动删除阈值 (Mbps)", settings.bandwidthAutoDeleteThresholdMbps, TestLimits.bandwidthAutoDeleteThresholdMbps) { value ->
                    persistSettings { it.copy(bandwidthAutoDeleteThresholdMbps = value) }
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
private fun DeleteTimeoutRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsListSectionHeader("节点清理")
    SettingsListSwitchRow(
        icon = Icons.Outlined.DeleteOutline, title = "自动删除超时节点",
        subtitle = "",
        checked = checked, onCheckedChange = onChange
    )
}

@Composable
internal fun AutoSelectionRules(settings: SpeedTestSettings, onSave: (SpeedTestSettings) -> Unit) {
    var draft by remember(settings) { mutableStateOf(settings) }
    fun save(updated: SpeedTestSettings) {
        draft = updated
        onSave(updated)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SpeedTestStage.entries.forEachIndexed { index, stage ->
            if (SpeedTestStage.entries.getOrNull(index - 1)?.category != stage.category) {
                SettingsListSectionHeader(stage.category.title)
            }
            val enabled = draft.isStageEnabled(stage)
            SettingsListSwitchRow(
                icon = stage.settingsIcon(),
                title = "${stage.number}. ${stage.title}",
                subtitle = "",
                checked = enabled,
                onCheckedChange = { checked ->
                    save(when (stage) {
                        SpeedTestStage.TCPING -> draft.copy(tcpingEnabled = checked)
                        SpeedTestStage.URL_TEST -> draft.copy(urlTestEnabled = checked)
                        SpeedTestStage.PACKET_LOSS -> draft.copy(packetLossEnabled = checked)
                        SpeedTestStage.BANDWIDTH -> draft.copy(bandwidthEnabled = checked)
                        SpeedTestStage.IP_QUALITY -> draft.copy(unlockTestsEnabled = checked)
                    })
                }
            )
            if (enabled) {
                when (stage) {
                    SpeedTestStage.PACKET_LOSS -> {
                        RangeInput("丢包率上限 (%)", draft.packetLossMaxPercent, TestLimits.packetLossMaxPercent) { value ->
                            save(draft.copy(packetLossMaxPercent = value))
                        }
                    }
                    SpeedTestStage.IP_QUALITY -> Unit
                    else -> {
                        val selection = draft.selectionFor(stage)
                        var input by remember(stage, selection) { mutableStateOf(selection.value.toString()) }
                        fun retain(mode: SpeedTestSelectionMode, value: Int) {
                            save(when (stage) {
                                SpeedTestStage.TCPING -> draft.copy(tcpingSelectionMode = mode, tcpingSelectionValue = value)
                                SpeedTestStage.URL_TEST -> draft.copy(urlTestSelectionMode = mode, urlTestSelectionValue = value)
                                SpeedTestStage.BANDWIDTH -> draft.copy(bandwidthSelectionMode = mode, bandwidthSelectionValue = value)
                            })
                        }
                        ResultRetentionInput(
                            label = "保留排名靠前的线路",
                            mode = selection.mode,
                            value = input,
                            onModeChange = { mode ->
                                if (mode != selection.mode) {
                                    val value = if (mode == SpeedTestSelectionMode.COUNT) SpeedTestSettings.DEFAULT_COUNT
                                        else SpeedTestSettings().selectionFor(stage).value
                                    retain(mode, value)
                                }
                            },
                            onValueChange = { text ->
                                val max = if (selection.mode == SpeedTestSelectionMode.PERCENT) 100 else Int.MAX_VALUE
                                if (text.isEmpty()) input = text
                                text.toIntOrNull()?.takeIf { it in 1..max }?.let {
                                    input = it.toString()
                                    retain(selection.mode, it)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRetentionInput(
    label: String,
    mode: SpeedTestSelectionMode,
    value: String,
    onModeChange: (SpeedTestSelectionMode) -> Unit,
    onValueChange: (String) -> Unit
) {
    var unitMenuExpanded by remember { mutableStateOf(false) }
    val unit = if (mode == SpeedTestSelectionMode.PERCENT) "%" else "个"

    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter(Char::isDigit)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        trailingIcon = {
            Box {
                Text(
                    text = unit,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { unitMenuExpanded = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                AppDropdownMenu(
                    expanded = unitMenuExpanded,
                    onDismissRequest = { unitMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("%") },
                        onClick = {
                            unitMenuExpanded = false
                            onModeChange(SpeedTestSelectionMode.PERCENT)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("个") },
                        onClick = {
                            unitMenuExpanded = false
                            onModeChange(SpeedTestSelectionMode.COUNT)
                        }
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)
    )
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
