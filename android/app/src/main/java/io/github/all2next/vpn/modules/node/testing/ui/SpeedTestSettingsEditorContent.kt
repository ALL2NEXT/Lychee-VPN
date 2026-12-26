package io.github.all2next.vpn.modules.node.testing.ui

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Link
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import androidx.compose.material3.Checkbox
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.UrlTestTargets
import io.github.all2next.vpn.shared.model.UnlockTestCatalog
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

    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SettingsListSectionHeader("测试参数")
        when (stage) {
            SpeedTestStage.TCPING -> {
                SettingsListSectionHeader(SpeedTestStage.TCPING.title)
                NumericInput("超时", draftSettings.tcpingTimeoutMs, TestLimits.tcpingTimeout) { value ->
                    persistSettings { it.copy(tcpingTimeoutMs = value) }
                }
                ConcurrencyInput("并发", draftSettings.tcpingConcurrency, TestLimits.tcpingConcurrency) { value ->
                    persistSettings { it.copy(tcpingConcurrency = value) }
                }
            }
            SpeedTestStage.URL_TEST -> {
                Text("通过当前内核执行一次 204 请求并记录延迟。", Modifier.padding(16.dp))
                NumericInput("超时", draftSettings.urlTestTimeoutMs, TestLimits.urlTestTimeout) { value ->
                    persistSettings { it.copy(urlTestTimeoutMs = value) }
                }
                ConcurrencyInput("并发", draftSettings.urlTestConcurrency, TestLimits.urlTestConcurrency) { value ->
                    persistSettings { it.copy(urlTestConcurrency = value) }
                }
                SettingsListSectionHeader("测试地址")
                TestValueRow("204 URL 地址", settings.urlTestUrl, UrlTestTargets::normalize) { value ->
                    persistSettings { it.copy(urlTestUrl = value) }
                }
                SettingsListSectionHeader("策略组自动选择")
                NumericInput("测速间隔", draftSettings.policyIntervalSeconds, TestLimits.policyInterval, " 秒") { value ->
                    persistSettings { it.copy(policyIntervalSeconds = value, policyIdleSeconds = maxOf(value, it.policyIdleSeconds)) }
                }
                NumericInput("延迟容差", draftSettings.policyToleranceMs, TestLimits.policyTolerance) { value ->
                    persistSettings { it.copy(policyToleranceMs = value) }
                }
                NumericInput("空闲超时", draftSettings.policyIdleSeconds,
                    draftSettings.policyIntervalSeconds..TestLimits.policyIdle.last, " 秒") { value ->
                    persistSettings { it.copy(policyIdleSeconds = value) }
                }
            }
            SpeedTestStage.BANDWIDTH -> {
                NumericInput("测速时长", draftSettings.bandwidthTestDurationMs, TestLimits.bandwidthDuration) { value ->
                    persistSettings { it.copy(bandwidthTestDurationMs = value) }
                }
                ConcurrencyInput("并发", draftSettings.bandwidthTestConcurrency, TestLimits.bandwidthTestConcurrency) { value ->
                    persistSettings { it.copy(bandwidthTestConcurrency = value) }
                }
                SettingsListSectionHeader("测试地址")
                TestValueRow("带宽下载地址", settings.bandwidthTestUrl, BandwidthTestTargets::normalize) { value ->
                    persistSettings { it.copy(bandwidthTestUrl = value) }
                }
            }
            SpeedTestStage.IP_QUALITY -> {
                ConcurrencyInput("节点并发", draftSettings.unlockTestConcurrency, TestLimits.unlockTestConcurrency) { value ->
                    persistSettings { it.copy(unlockTestConcurrency = value) }
                }
                ConcurrencyInput("服务请求并发", draftSettings.unlockTestRequestConcurrency, TestLimits.unlockTestRequestConcurrency) { value ->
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
    SpeedTestStage.BANDWIDTH -> Icons.Outlined.Speed
    SpeedTestStage.IP_QUALITY -> Icons.Outlined.PlayArrow
}

@Composable
private fun ConcurrencyInput(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    NumericInput(label, value.toLong(), range.first.toLong()..range.last.toLong(), unit = "") { onChange(it.toInt()) }
}

@Composable
internal fun NumericInput(
    label: String,
    value: Long,
    range: LongProgression,
    unit: String = " ms",
    onChange: (Long) -> Unit
) {
    val hint = "${range.first}–${range.last}"
    var input by remember(value) { mutableStateOf(value.toString()) }
    val number = input.toLongOrNull()?.takeIf {
        it in range.first..range.last && it == range.snap(it)
    }
    Column(Modifier.padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            OutlinedTextField(
                value = input,
                onValueChange = { updated ->
                    if (updated.all(Char::isDigit)) {
                        input = updated
                        updated.toLongOrNull()
                            ?.takeIf { it in range.first..range.last && it == range.snap(it) }
                            ?.let { if (it != value) onChange(it) }
                    }
                },
                modifier = Modifier.width(144.dp).semantics { contentDescription = label },
                label = { Text("$hint$unit") },
                supportingText = if (number == null && input.isNotEmpty() && range.step > 1) {
                    { Text("步长 ${range.step}$unit") }
                } else null,
                isError = number == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
    }
}

@Composable
private fun TestValueRow(
    title: String,
    value: String,
    normalize: (String) -> String?,
    onSave: (String) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    SettingsListRow(
        icon = Icons.Outlined.Link,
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
                    label = { Text("URL") },
                    isError = normalized == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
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
