package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
    var editingIp by rememberSaveable { mutableStateOf(false) }
    var editingProbes by rememberSaveable { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val stageEditor = editingStage
    val detailTitle = when {
        editingRules -> "自动优选规则"
        editingProbes -> "地址类型与超时"
        editingIp -> "IP检测API设置"
        else -> stageEditor?.title
    }
    // 每个子页单独持有导航栏的返回状态，列表滚动状态留在外层。
    key(detailTitle) {
        AppScreenScaffold(
            title = detailTitle ?: "测试设置",
            contentPadding = PaddingValues(0.dp),
            actions = {
                if (editingIp && !editingProbes) {
                    IconButton(onClick = { editingProbes = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = "地址类型与超时")
                    }
                }
            },
            onBack = {
                when {
                    editingRules -> editingRules = false
                    stageEditor != null -> editingStage = null
                    editingProbes -> editingProbes = false
                    editingIp -> editingIp = false
                    else -> onBack()
                }
            }
        ) {
            if (editingRules) {
                AutoSelectionRules(settings, onSave)
            } else if (editingIp) {
                IpAddressTestSettingsEditorContent(
                    editingProbes = editingProbes,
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
                        subtitle = "",
                        onClick = { editingRules = true }
                    )
                    SpeedTestCategory.entries.forEach { category ->
                        SettingsListSectionHeader(category.title)
                        if (category == SpeedTestCategory.IP_QUALITY) {
                            SettingsListRow(
                                icon = Icons.Outlined.Public,
                                title = "IP检测API设置",
                                subtitle = "",
                                onClick = { editingIp = true }
                            )
                        }
                        SpeedTestStage.entries.filter { it.category == category }.forEach { stage ->
                            SettingsListRow(
                                icon = stage.settingsIcon(),
                                title = stage.title,
                                subtitle = "",
                                onClick = { editingStage = stage }
                            )
                        }
                    }
                }
            }
        }
    }
}
