package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import io.github.all2next.vpn.shared.ui.AppDropdownMenu
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.isStageEnabled
import io.github.all2next.vpn.shared.model.selectionFor
import io.github.all2next.vpn.shared.model.UrlTestTargets
import io.github.all2next.vpn.shared.model.UnlockTestCatalog
import io.github.all2next.vpn.shared.model.UnlockTestCategory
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

    var unlockTestIds by remember(settings.unlockTestIds) {
        mutableStateOf(settings.unlockTestIds)
    }
    var tcpingAutoDeleteTimeoutNodes by remember(settings.tcpingAutoDeleteTimeoutNodes) {
        mutableStateOf(settings.tcpingAutoDeleteTimeoutNodes)
    }
    var urlTestAutoDeleteTimeoutNodes by remember(settings.urlTestAutoDeleteTimeoutNodes) {
        mutableStateOf(settings.urlTestAutoDeleteTimeoutNodes)
    }
    var bandwidthAutoDeleteLowSpeedNodes by remember(settings.bandwidthAutoDeleteLowSpeedNodes) {
        mutableStateOf(settings.bandwidthAutoDeleteLowSpeedNodes)
    }
    var bandwidthAutoDeleteThreshold by remember(settings.bandwidthAutoDeleteThresholdMbps) {
        mutableStateOf(settings.bandwidthAutoDeleteThresholdMbps.toString())
    }
    var urlTestUrl by remember(settings.urlTestUrl) { mutableStateOf(settings.urlTestUrl) }
    var urlTestBackupUrl by remember(settings.urlTestBackupUrl) {
        mutableStateOf(settings.urlTestBackupUrl)
    }
    var bandwidthUrl by remember(settings.bandwidthTestUrl) { mutableStateOf(settings.bandwidthTestUrl) }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (stage == SpeedTestStage.TCPING) {
            SpeedTestStageCard(
                title = SpeedTestStage.TCPING.title
            ) {
                SliderInput("超时", settings.tcpingTimeoutMs, 500L..Long.MAX_VALUE, 100L) { value ->
                    persistSettings { it.copy(tcpingTimeoutMs = value) }
                }
                ConcurrencyInput("并发", settings.tcpingConcurrency, 512) { value ->
                    persistSettings { it.copy(tcpingConcurrency = value) }
                }
                AutoDeleteSwitchRow(
                    label = "自动删除 TCPing 超时节点",
                    checked = tcpingAutoDeleteTimeoutNodes,
                    onCheckedChange = { checked ->
                        tcpingAutoDeleteTimeoutNodes = checked
                        persistSettings { settings -> settings.copy(tcpingAutoDeleteTimeoutNodes = checked) }
                    }
                )
                Text(
                    "仅删除本项测试中超时的节点；当前正在连接的节点会保留。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (stage == SpeedTestStage.URL_TEST) {
            SpeedTestStageCard(
                title = SpeedTestStage.URL_TEST.title
            ) {
                SliderInput("预热建连超时", settings.urlTestWarmupTimeoutMs, 500L..60_000L, 100L) { value ->
                    persistSettings { it.copy(urlTestWarmupTimeoutMs = value) }
                }
                SliderInput("延迟测量超时", settings.urlTestMeasurementTimeoutMs, 500L..60_000L, 100L) { value ->
                    persistSettings { it.copy(urlTestMeasurementTimeoutMs = value) }
                }
                Text(
                    "预热超时限制首次请求的建连和响应；测量超时只限制第二次暖连接请求。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ConcurrencyInput("并发", settings.urlTestConcurrency, 128) { value ->
                    persistSettings { it.copy(urlTestConcurrency = value) }
                }
                OutlinedTextField(
                    value = urlTestUrl,
                    onValueChange = { text ->
                        urlTestUrl = text
                        UrlTestTargets.normalize(text)?.let { value ->
                            persistSettings { settings -> settings.copy(urlTestUrl = value) }
                        }
                    },
                    label = { Text("204 URL 地址") },
                    singleLine = true,
                    isError = UrlTestTargets.normalize(urlTestUrl) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlTestBackupUrl,
                    onValueChange = { text ->
                        urlTestBackupUrl = text
                        UrlTestTargets.normalizeOptional(text)?.let { value ->
                            persistSettings { settings -> settings.copy(urlTestBackupUrl = value) }
                        }
                    },
                    label = { Text("备用 204 URL（可留空）") },
                    singleLine = true,
                    isError = UrlTestTargets.normalizeOptional(urlTestBackupUrl) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "主地址超时或遇到临时连接错误时尝试备用地址；留空则不使用备用地址。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AutoDeleteSwitchRow(
                    label = "自动删除 URL Test 超时节点",
                    checked = urlTestAutoDeleteTimeoutNodes,
                    onCheckedChange = { checked ->
                        urlTestAutoDeleteTimeoutNodes = checked
                        persistSettings { settings -> settings.copy(urlTestAutoDeleteTimeoutNodes = checked) }
                    }
                )
                Text(
                    "仅删除本项测试中超时的节点；当前正在连接的节点会保留。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (stage == SpeedTestStage.PACKET_LOSS) {
            SpeedTestStageCard(title = stage.title) {
                Text("通过物理网络向线路服务器发送 ICMP 请求。无响应可能是服务器禁用 ICMP，不能据此判断线路不可用。")
                RangeInput("检测次数", settings.packetLossCount, 5..100) { value ->
                    persistSettings { it.copy(packetLossCount = value) }
                }
                RangeInput("发包间隔 (ms)", settings.packetLossIntervalMs, 100..2000) { value ->
                    persistSettings { it.copy(packetLossIntervalMs = value) }
                }
                SliderInput("单包超时", settings.packetLossTimeoutMs.toLong(), 200L..5_000L, 100L) { value ->
                    persistSettings { it.copy(packetLossTimeoutMs = value.toInt()) }
                }
                RangeInput("数据大小 (字节)", settings.packetLossPayloadBytes, 8..1200) { value ->
                    persistSettings { it.copy(packetLossPayloadBytes = value) }
                }
                ConcurrencyInput("并发服务器数", settings.packetLossConcurrency, 32) { value ->
                    persistSettings { it.copy(packetLossConcurrency = value) }
                }
            }
        }

        if (stage == SpeedTestStage.BANDWIDTH) {
            SpeedTestStageCard(
                title = SpeedTestStage.BANDWIDTH.title
            ) {
                SliderInput("测速时长", settings.bandwidthTestDurationMs, 1_000L..Long.MAX_VALUE, 500L) { value ->
                    persistSettings { it.copy(bandwidthTestDurationMs = value) }
                }
                ConcurrencyInput("并发", settings.bandwidthTestConcurrency, 3) { value ->
                    persistSettings { it.copy(bandwidthTestConcurrency = value) }
                }
                OutlinedTextField(
                    value = bandwidthUrl,
                    onValueChange = { text ->
                        bandwidthUrl = text
                        BandwidthTestTargets.normalize(text)?.let { value ->
                            persistSettings { settings -> settings.copy(bandwidthTestUrl = value) }
                        }
                    },
                    label = { Text("带宽下载地址") },
                    singleLine = true,
                    isError = BandwidthTestTargets.normalize(bandwidthUrl) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "带宽地址应指向可下载内容。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AutoDeleteSwitchRow(
                    label = "自动删除低带宽节点",
                    checked = bandwidthAutoDeleteLowSpeedNodes,
                    onCheckedChange = { checked ->
                        bandwidthAutoDeleteLowSpeedNodes = checked
                        persistSettings { settings -> settings.copy(bandwidthAutoDeleteLowSpeedNodes = checked) }
                    }
                )
                OutlinedTextField(
                    value = bandwidthAutoDeleteThreshold,
                    onValueChange = { text ->
                        val valueText = text.filter(Char::isDigit)
                        bandwidthAutoDeleteThreshold = valueText
                        valueText.toIntOrNull()?.takeIf { value -> value in 0..100_000 }?.let { value ->
                            persistSettings { settings -> settings.copy(bandwidthAutoDeleteThresholdMbps = value) }
                        }
                    },
                    label = { Text("自动删除阈值 (Mbps)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "低于阈值的节点会在本项测试后删除；当前正在连接的节点会保留。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (stage == SpeedTestStage.IP_QUALITY) {
                SpeedTestStageCard(
                    title = SpeedTestStage.IP_QUALITY.title
                ) {
                    Text(
                        if (unlockTestIds.isEmpty()) "未选择检测项目" else "已选 ${unlockTestIds.size} 项",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "手动测试和自动优选使用相同的服务列表。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ConcurrencyInput("节点并发", settings.unlockTestConcurrency, SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY) { value ->
                        persistSettings { it.copy(unlockTestConcurrency = value) }
                    }
                    ConcurrencyInput("服务请求并发", settings.unlockTestRequestConcurrency, SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY) { value ->
                        persistSettings { it.copy(unlockTestRequestConcurrency = value) }
                    }
                    UnlockTestCategory.entries.forEach { category ->
                    Text(
                        text = category.title,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    UnlockTestCatalog.definitions
                        .filter { it.category == category }
                        .forEach { definition ->
                            val checked = definition.id in unlockTestIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val updatedIds = if (checked) {
                                            unlockTestIds - definition.id
                                        } else {
                                            unlockTestIds + definition.id
                                        }
                                        unlockTestIds = updatedIds
                                        persistSettings { settings -> settings.copy(unlockTestIds = updatedIds) }
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { selected ->
                                        val updatedIds = if (selected) {
                                            unlockTestIds + definition.id
                                        } else {
                                            unlockTestIds - definition.id
                                        }
                                        unlockTestIds = updatedIds
                                        persistSettings { settings -> settings.copy(unlockTestIds = updatedIds) }
                                    }
                                )
                                Surface(
                                    modifier = Modifier.size(32.dp),
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color.White
                                ) {
                                    Image(
                                        painter = painterResource(unlockTestIconResource(definition.id)),
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize().padding(4.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                Text(definition.name, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
        }

        }
}

@Composable
internal fun AutoSelectionRules(settings: SpeedTestSettings, onSave: (SpeedTestSettings) -> Unit) {
    var draft by remember(settings) { mutableStateOf(settings) }
    fun save(updated: SpeedTestSettings) {
        draft = updated
        onSave(updated)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "仅在点击优选连接或重新优选时生效。按以下顺序筛选当前分组，关闭的项目仍可手动测试。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SpeedTestStage.entries.forEachIndexed { index, stage ->
            if (SpeedTestStage.entries.getOrNull(index - 1)?.category != stage.category) {
                Text(stage.category.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            val enabled = draft.isStageEnabled(stage)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${stage.number}. ${stage.title}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(checked = enabled, onCheckedChange = { checked ->
                        save(when (stage) {
                            SpeedTestStage.TCPING -> draft.copy(tcpingEnabled = checked)
                            SpeedTestStage.URL_TEST -> draft.copy(urlTestEnabled = checked)
                            SpeedTestStage.PACKET_LOSS -> draft.copy(packetLossEnabled = checked)
                            SpeedTestStage.BANDWIDTH -> draft.copy(bandwidthEnabled = checked)
                            SpeedTestStage.IP_QUALITY -> draft.copy(unlockTestsEnabled = checked)
                        })
                    })
                }
                if (enabled) {
                    when (stage) {
                        SpeedTestStage.PACKET_LOSS -> {
                            RangeInput("丢包率上限 (%)", draft.packetLossMaxPercent, 0..100) { value ->
                                save(draft.copy(packetLossMaxPercent = value))
                            }
                            Text("超出上限的线路不参与本轮优选。无响应或检测失败的线路保留并排在后面。")
                        }
                        SpeedTestStage.IP_QUALITY -> Text(
                            if (draft.unlockTestIds.isEmpty()) "尚未选择服务，请在节点测试中选择。未选择时跳过此项。"
                            else "仅保留全部支持所选 ${draft.unlockTestIds.size} 项服务的线路。",
                            style = MaterialTheme.typography.bodyMedium
                        )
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
                                    val count = if (mode == SpeedTestSelectionMode.PERCENT) selection.value.coerceAtMost(100) else selection.value
                                    retain(mode, count)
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
}

@Composable
private fun AutoDeleteSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SpeedTestStageCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            content()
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
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ConcurrencyInput(label: String, value: Int, max: Int, onChange: (Int) -> Unit) {
    SliderInput(label, value.toLong(), 1L..max.toLong(), 1L, unit = "") { onChange(it.toInt()) }
}

@Composable
private fun SliderInput(
    label: String,
    value: Long,
    range: LongRange,
    step: Long,
    unit: String = " ms",
    onChange: (Long) -> Unit
) {
    // TCPing 和测速时长允许手输超过滑动条上限的值。
    val sliderMax = range.last.coerceAtMost(60_000L)
    val hint = if (range.last == Long.MAX_VALUE) "≥ ${range.first}" else "${range.first}–${range.last}"
    var editing by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Long?>(null) }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            TextButton(onClick = { editing = true }) {
                Text("${preview ?: value}$unit", fontWeight = FontWeight.SemiBold)
            }
        }
        Slider(
            value = (preview ?: value).coerceIn(range.first, sliderMax).toFloat(),
            valueRange = range.first.toFloat()..sliderMax.toFloat(),
            steps = if (sliderMax <= 32) sliderMax.toInt() - 2 else 0,
            onValueChange = { raw -> preview = (raw / step).roundToLong() * step },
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
        val number = input.text.toLongOrNull()?.takeIf { it in range }
        AppAlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { if (it.text.all(Char::isDigit)) input = it },
                    label = { Text("$hint$unit") },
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
    var text by remember(value) { mutableStateOf(value.toString()) }
    NumberInput("$label（${range.first}–${range.last}）", text) {
        text = it
        it.toIntOrNull()?.takeIf { number -> number in range }?.let(onChange)
    }
    if (text.toIntOrNull() !in range) {
        Text("超出范围，仍使用 $value", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun NumberInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter(Char::isDigit)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}
