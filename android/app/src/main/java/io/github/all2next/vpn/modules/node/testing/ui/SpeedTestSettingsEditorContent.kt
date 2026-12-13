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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    var tcpingTimeout by remember(settings.tcpingTimeoutMs) { mutableStateOf(settings.tcpingTimeoutMs.toString()) }
    var urlWarmupTimeout by remember(settings.urlTestWarmupTimeoutMs) {
        mutableStateOf(settings.urlTestWarmupTimeoutMs.toString())
    }
    var urlMeasurementTimeout by remember(settings.urlTestMeasurementTimeoutMs) {
        mutableStateOf(settings.urlTestMeasurementTimeoutMs.toString())
    }
    var bandwidthDuration by remember(settings.bandwidthTestDurationMs) { mutableStateOf(settings.bandwidthTestDurationMs.toString()) }
    var tcpingConcurrencyMode by remember(settings.tcpingConcurrencyMode) {
        mutableStateOf(settings.tcpingConcurrencyMode)
    }
    var tcpingConcurrency by remember(settings.tcpingConcurrency) { mutableStateOf(settings.tcpingConcurrency.toString()) }
    var urlConcurrencyMode by remember(settings.urlTestConcurrencyMode) {
        mutableStateOf(settings.urlTestConcurrencyMode)
    }
    var urlConcurrency by remember(settings.urlTestConcurrency) { mutableStateOf(settings.urlTestConcurrency.toString()) }
    var bandwidthConcurrencyMode by remember(settings.bandwidthTestConcurrencyMode) {
        mutableStateOf(settings.bandwidthTestConcurrencyMode)
    }
    var bandwidthConcurrency by remember(settings.bandwidthTestConcurrency) { mutableStateOf(settings.bandwidthTestConcurrency.toString()) }
    var linkTypeConcurrencyMode by remember(settings.linkTypeConcurrencyMode) {
        mutableStateOf(settings.linkTypeConcurrencyMode)
    }
    var linkTypeConcurrency by remember(settings.linkTypeConcurrency) {
        mutableStateOf(settings.linkTypeConcurrency.toString())
    }
    var unlockTestConcurrencyMode by remember(settings.unlockTestConcurrencyMode) {
        mutableStateOf(settings.unlockTestConcurrencyMode)
    }
    var unlockTestConcurrency by remember(settings.unlockTestConcurrency) {
        mutableStateOf(settings.unlockTestConcurrency.toString())
    }
    var unlockTestRequestConcurrency by remember(settings.unlockTestRequestConcurrency) {
        mutableStateOf(settings.unlockTestRequestConcurrency.toString())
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
                NumberInput("超时 (ms)", tcpingTimeout) {
                    tcpingTimeout = it
                    it.toLongOrNull()?.takeIf { value -> value >= 500L }?.let { value ->
                        persistSettings { settings -> settings.copy(tcpingTimeoutMs = value) }
                    }
                }
                ConcurrencyInput(
                    mode = tcpingConcurrencyMode,
                    value = tcpingConcurrency,
                    onModeChange = { mode ->
                        tcpingConcurrencyMode = mode
                        persistSettings { settings -> settings.copy(tcpingConcurrencyMode = mode) }
                    },
                    onValueChange = { text ->
                        tcpingConcurrency = text
                        val max = if (tcpingConcurrencyMode == SpeedTestSelectionMode.PERCENT) 100 else 512
                        text.toIntOrNull()?.takeIf { value -> value in 1..max }?.let { value ->
                            persistSettings { settings -> settings.copy(tcpingConcurrency = value) }
                        }
                    }
                )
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
                NumberInput("预热建连超时 (ms)", urlWarmupTimeout) {
                    urlWarmupTimeout = it
                    it.toLongOrNull()?.takeIf { value -> value in 500L..60_000L }?.let { value ->
                        persistSettings { settings -> settings.copy(urlTestWarmupTimeoutMs = value) }
                    }
                }
                NumberInput("延迟测量超时 (ms)", urlMeasurementTimeout) {
                    urlMeasurementTimeout = it
                    it.toLongOrNull()?.takeIf { value -> value in 500L..60_000L }?.let { value ->
                        persistSettings { settings -> settings.copy(urlTestMeasurementTimeoutMs = value) }
                    }
                }
                Text(
                    "预热超时限制首次请求的建连和响应；测量超时只限制第二次暖连接请求。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ConcurrencyInput(
                    mode = urlConcurrencyMode,
                    value = urlConcurrency,
                    onModeChange = { mode ->
                        urlConcurrencyMode = mode
                        persistSettings { settings -> settings.copy(urlTestConcurrencyMode = mode) }
                    },
                    onValueChange = { text ->
                        urlConcurrency = text
                        val max = if (urlConcurrencyMode == SpeedTestSelectionMode.PERCENT) 100 else 128
                        text.toIntOrNull()?.takeIf { value -> value in 1..max }?.let { value ->
                            persistSettings { settings -> settings.copy(urlTestConcurrency = value) }
                        }
                    }
                )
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

        if (stage == SpeedTestStage.BANDWIDTH) {
            SpeedTestStageCard(
                title = SpeedTestStage.BANDWIDTH.title
            ) {
                NumberInput("测速时长 (ms)", bandwidthDuration) {
                    bandwidthDuration = it
                    it.toLongOrNull()?.takeIf { value -> value >= 1_000L }?.let { value ->
                        persistSettings { settings -> settings.copy(bandwidthTestDurationMs = value) }
                    }
                }
                ConcurrencyInput(
                    mode = bandwidthConcurrencyMode,
                    value = bandwidthConcurrency,
                    onModeChange = { mode ->
                        bandwidthConcurrencyMode = mode
                        persistSettings { settings -> settings.copy(bandwidthTestConcurrencyMode = mode) }
                    },
                    onValueChange = { text ->
                        bandwidthConcurrency = text
                        val max = if (bandwidthConcurrencyMode == SpeedTestSelectionMode.PERCENT) 100 else 3
                        text.toIntOrNull()?.takeIf { value -> value in 1..max }?.let { value ->
                            persistSettings { settings -> settings.copy(bandwidthTestConcurrency = value) }
                        }
                    }
                )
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

        if (stage == SpeedTestStage.LINK_TYPE) {
                SpeedTestStageCard(
                    title = SpeedTestStage.LINK_TYPE.title
                ) {
                    Text(
                        "识别直连、普通中转和 CDN 中转线路。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ConcurrencyInput(
                        label = "节点并发",
                        mode = linkTypeConcurrencyMode,
                        value = linkTypeConcurrency,
                        onModeChange = { mode ->
                            linkTypeConcurrencyMode = mode
                            persistSettings { it.copy(linkTypeConcurrencyMode = mode) }
                        },
                        onValueChange = { text ->
                            linkTypeConcurrency = text
                            val max = if (linkTypeConcurrencyMode == SpeedTestSelectionMode.PERCENT) {
                                100
                            } else {
                                SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY
                            }
                            text.toIntOrNull()?.takeIf { it in 1..max }?.let { value ->
                                persistSettings { it.copy(linkTypeConcurrency = value) }
                            }
                        }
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
                    ConcurrencyInput(
                        label = "节点并发",
                        mode = unlockTestConcurrencyMode,
                        value = unlockTestConcurrency,
                        onModeChange = { mode ->
                            unlockTestConcurrencyMode = mode
                            persistSettings { it.copy(unlockTestConcurrencyMode = mode) }
                        },
                        onValueChange = { text ->
                            unlockTestConcurrency = text
                            val max = if (unlockTestConcurrencyMode == SpeedTestSelectionMode.PERCENT) {
                                100
                            } else {
                                SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY
                            }
                            text.toIntOrNull()?.takeIf { it in 1..max }?.let { value ->
                                persistSettings { it.copy(unlockTestConcurrency = value) }
                            }
                        }
                    )
                    NumberInput("服务请求并发", unlockTestRequestConcurrency) { text ->
                        unlockTestRequestConcurrency = text
                        text.toIntOrNull()
                            ?.takeIf { it in 1..SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY }
                            ?.let { value ->
                                persistSettings { it.copy(unlockTestRequestConcurrency = value) }
                            }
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
            "仅在首页开启自动优选线路时生效。按以下顺序筛选当前分组，关闭的项目仍可手动测试。",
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
                            SpeedTestStage.BANDWIDTH -> draft.copy(bandwidthEnabled = checked)
                            SpeedTestStage.LINK_TYPE -> draft.copy(linkTypeTestEnabled = checked)
                            SpeedTestStage.IP_QUALITY -> draft.copy(unlockTestsEnabled = checked)
                        })
                    })
                }
                if (enabled) {
                    when (stage) {
                        SpeedTestStage.LINK_TYPE -> {
                            Text("保留以下线路类型", style = MaterialTheme.typography.bodyMedium)
                            LinkTypeFilterRow("直连", draft.linkTypeAcceptDirect) { save(draft.copy(linkTypeAcceptDirect = it)) }
                            LinkTypeFilterRow("普通中转", draft.linkTypeAcceptRelay) { save(draft.copy(linkTypeAcceptRelay = it)) }
                            LinkTypeFilterRow("CDN 中转", draft.linkTypeAcceptCdnRelay) { save(draft.copy(linkTypeAcceptCdnRelay = it)) }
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
private fun LinkTypeFilterRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label)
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
private fun ConcurrencyInput(
    label: String = "并发",
    mode: SpeedTestSelectionMode,
    value: String,
    onModeChange: (SpeedTestSelectionMode) -> Unit,
    onValueChange: (String) -> Unit
) {
    ResultRetentionInput(
        label = label,
        mode = mode,
        value = value,
        onModeChange = onModeChange,
        onValueChange = onValueChange
    )
    Text(
        text = "百分比按本项待测试节点数计算",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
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
                DropdownMenu(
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
