package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestCategory
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.flow.StateFlow

@Composable
fun SpeedTestSettingsScreen(
    settingsFlow: StateFlow<SpeedTestSettings>,
    ipAddressSettingsFlow: StateFlow<IpAddressTestSettings>,
    onSettingsChanged: (SpeedTestSettings) -> Unit,
    onIpAddressSettingsChanged: (IpAddressTestSettings) -> Unit,
    onBack: () -> Unit
) {
    val settings by settingsFlow.collectAsStateWithLifecycle()
    val ipSettings by ipAddressSettingsFlow.collectAsStateWithLifecycle()
    SpeedTestSettingsPage(settings, ipSettings, onIpAddressSettingsChanged, onSettingsChanged, onBack)
}

@Composable
private fun SpeedTestSettingsPage(
    settings: SpeedTestSettings,
    ipAddressTestSettings: IpAddressTestSettings,
    onIpAddressTestSettingsChange: (IpAddressTestSettings) -> Unit,
    onSave: (SpeedTestSettings) -> Unit,
    onBack: () -> Unit
) {
    var editingRules by rememberSaveable { mutableStateOf(false) }
    var editingStage by rememberSaveable { mutableStateOf<SpeedTestStage?>(null) }
    var addressEditor by rememberSaveable { mutableStateOf<AddressTest?>(null) }
    val scrollState = rememberScrollState()
    val stageEditor = editingStage
    val address = addressEditor
    val detailTitle = if (editingRules) "自动优选规则" else stageEditor?.title ?: address?.title
    // 每个子页单独持有导航栏的返回状态，列表滚动状态留在外层。
    key(detailTitle) {
        AppScreenScaffold(
            title = detailTitle ?: "节点测试",
            contentPadding = PaddingValues(0.dp),
            onBack = {
                when {
                    editingRules -> editingRules = false
                    stageEditor != null -> editingStage = null
                    address != null -> addressEditor = null
                    else -> onBack()
                }
            }
        ) {
            if (editingRules) {
                AutoSelectionRules(settings, onSave)
            } else if (address != null) {
                IpAddressTestSettingsEditorContent(
                    entry = address == AddressTest.ENTRY,
                    settings = ipAddressTestSettings,
                    modifier = Modifier.fillMaxSize(),
                    onSettingsChange = onIpAddressTestSettingsChange
                )
            } else if (stageEditor != null) {
                SpeedTestSettingsEditorContent(
                    settings = settings,
                    stage = stageEditor,
                    modifier = Modifier.fillMaxSize(),
                    onSettingsChange = onSave
                )
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(bottom = 24.dp)) {
                    SettingsListSectionHeader("自动优选")
                    SettingsListRow(
                        icon = Icons.Outlined.Tune,
                        title = "自动优选规则",
                        subtitle = "参与优选的测试项、保留数量和解锁条件",
                        onClick = { editingRules = true }
                    )
                    SpeedTestCategory.entries.forEach { category ->
                        SettingsListSectionHeader(category.title)
                        if (category == SpeedTestCategory.IP_QUALITY) {
                            AddressTest.entries.forEach { test ->
                                IpAddressTestSettingsSummaryRow(test, ipAddressTestSettings) {
                                    addressEditor = test
                                }
                            }
                        }
                        SpeedTestStage.entries.filter { it.category == category }.forEach { stage ->
                            SpeedTestStageSummaryRow(stage, settings) { editingStage = stage }
                        }
                    }
                }
            }
        }
    }
}

private enum class AddressTest(val title: String) {
    ENTRY("入口检测"), EXIT("出口检测")
}

@Composable
private fun IpAddressTestSettingsSummaryRow(
    test: AddressTest,
    settings: IpAddressTestSettings,
    onClick: () -> Unit
) {
    val enabledFamilies = buildList {
        if (settings.ipv4Enabled) add("IPv4")
        if (settings.ipv6Enabled) add("IPv6")
    }.joinToString("/")
    val enabledProbeCount = settings.enabledProbeSources.size *
        (if (settings.ipv4Enabled) 1 else 0) +
        settings.enabledProbeSources.size * (if (settings.ipv6Enabled) 1 else 0)
    val summary = buildList {
        add(if (test == AddressTest.ENTRY) "服务器 IP · 地区 · CDN" else "IP · 地区 · CDN")
        add(enabledFamilies)
        if (test == AddressTest.EXIT) add("$enabledProbeCount 个探针")
        add("${settings.timeoutSeconds} 秒超时")
    }.filter(String::isNotBlank).joinToString(" · ")

    SettingsListRow(
        icon = if (test == AddressTest.ENTRY) Icons.AutoMirrored.Outlined.Login else Icons.AutoMirrored.Outlined.Logout,
        title = test.title,
        subtitle = summary,
        onClick = onClick
    )
}

@Composable
private fun SpeedTestStageSummaryRow(
    stage: SpeedTestStage,
    settings: SpeedTestSettings,
    onClick: () -> Unit
) {
    val summary = when (stage) {
        SpeedTestStage.TCPING -> "连接可达性 · ${settings.tcpingTimeoutMs} ms 超时"
        SpeedTestStage.URL_TEST -> "204 URL 连通性 · ${settings.urlTestUrl}"
        SpeedTestStage.PACKET_LOSS -> "入口 ICMP · ${settings.packetLossCount} 次 · 间隔 ${settings.packetLossIntervalMs} ms"
        SpeedTestStage.BANDWIDTH -> "下载测速 · ${settings.bandwidthTestDurationMs / 1_000f} 秒"
        SpeedTestStage.IP_QUALITY -> "已选择 ${settings.unlockTestIds.size} 项服务"
    }
    SettingsListRow(
        icon = stage.settingsIcon(),
        title = stage.title,
        subtitle = summary,
        subtitleMaxLines = 1,
        onClick = onClick
    )
}
