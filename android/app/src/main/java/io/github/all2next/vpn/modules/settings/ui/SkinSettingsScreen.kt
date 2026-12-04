package io.github.all2next.vpn.modules.settings.ui

import kotlinx.coroutines.flow.StateFlow
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.HomeNavigationStyle
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListChoiceRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow

@Composable
private fun SkinColorOption(
    name: String,
    color: Color,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier.width(56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Surface(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape),
            shape = CircleShape,
            color = if (enabled) color else color.copy(alpha = 0.38f),
            border = if (selected) {
                BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface)
            } else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            },
            onClick = onClick,
            enabled = enabled
        ) {}
        Text(
            text = name,
            fontSize = 10.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                alpha = if (enabled) 1f else 0.38f
            )
        )
    }
}

@Composable
fun SkinSettingsScreen(
    skinSettingsFlow: StateFlow<SkinSettings>,
    homeModuleSettingsFlow: StateFlow<HomeModuleSettings>,
    onUpdateSkinSettings: ((SkinSettings) -> SkinSettings) -> Unit,
    onHomeModuleSettingsChanged: (HomeModuleSettings) -> Unit,
    onBack: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val skinSettings by skinSettingsFlow.collectAsStateWithLifecycle()
    val homeModuleSettings by homeModuleSettingsFlow.collectAsStateWithLifecycle()
    val settings = skinSettings

    fun updateGlobalSettings(update: SkinSettings.() -> SkinSettings) {
        onUpdateSkinSettings { current -> current.update() }
    }

    AppScreenScaffold(
        title = "外观设置",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsListSectionHeader("全局外观")
            SettingsListChoiceRow(
                icon = Icons.Outlined.SwapHoriz,
                title = "导航栏样式",
                subtitle = settings.navigationStyle.displayName,
                options = HomeNavigationStyle.entries,
                selected = settings.navigationStyle,
                optionLabel = { it.displayName },
                onSelected = { style ->
                    updateGlobalSettings { copy(navigationStyle = style) }
                }
            )

            SettingsListSectionHeader("首页模块")
            SettingsListSwitchRow(
                icon = Icons.Outlined.Public,
                title = "显示 IP 出口检测",
                subtitle = "",
                checked = homeModuleSettings.showIpAddressTest,
                onCheckedChange = { enabled ->
                    onHomeModuleSettingsChanged(
                        homeModuleSettings.copy(showIpAddressTest = enabled)
                    )
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.FolderOpen,
                title = "显示选中组",
                subtitle = "",
                checked = homeModuleSettings.showSelectedGroup,
                onCheckedChange = { enabled ->
                    onHomeModuleSettingsChanged(
                        homeModuleSettings.copy(showSelectedGroup = enabled)
                    )
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Dns,
                title = "显示选中节点",
                subtitle = "",
                checked = homeModuleSettings.showSelectedNode,
                onCheckedChange = { enabled ->
                    onHomeModuleSettingsChanged(
                        homeModuleSettings.copy(showSelectedNode = enabled)
                    )
                }
            )

            SettingsListSectionHeader("首页测试面板展示项")
            SettingsListSwitchRow(
                icon = Icons.Outlined.Dns,
                title = "TCPing",
                subtitle = "",
                checked = SpeedTestStage.TCPING in settings.homeTestDisplayStages,
                onCheckedChange = { enabled ->
                    updateGlobalSettings {
                        withHomeTestStageVisible(SpeedTestStage.TCPING, enabled)
                    }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Public,
                title = "204Test",
                subtitle = "",
                checked = SpeedTestStage.URL_TEST in settings.homeTestDisplayStages,
                onCheckedChange = { enabled ->
                    updateGlobalSettings {
                        withHomeTestStageVisible(SpeedTestStage.URL_TEST, enabled)
                    }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Memory,
                title = "带宽",
                subtitle = "",
                checked = SpeedTestStage.BANDWIDTH in settings.homeTestDisplayStages,
                onCheckedChange = { enabled ->
                    updateGlobalSettings {
                        withHomeTestStageVisible(SpeedTestStage.BANDWIDTH, enabled)
                    }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Route,
                title = "链路类型",
                subtitle = "",
                checked = SpeedTestStage.LINK_TYPE in settings.homeTestDisplayStages,
                onCheckedChange = { enabled ->
                    updateGlobalSettings {
                        withHomeTestStageVisible(SpeedTestStage.LINK_TYPE, enabled)
                    }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.VpnKey,
                title = "解锁检测",
                subtitle = "",
                checked = SpeedTestStage.IP_QUALITY in settings.homeTestDisplayStages,
                onCheckedChange = { enabled ->
                    updateGlobalSettings {
                        withHomeTestStageVisible(SpeedTestStage.IP_QUALITY, enabled)
                    }
                }
            )

            SettingsListSectionHeader("节点卡片设置")
            SettingsListSwitchRow(
                icon = Icons.Outlined.Dns,
                title = "显示域名/IP",
                subtitle = "",
                checked = settings.showNodeAddress,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodeAddress = enabled) }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Numbers,
                title = "显示端口",
                subtitle = "",
                checked = settings.showNodePort,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodePort = enabled) }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Language,
                title = "显示协议",
                subtitle = "",
                checked = settings.showNodeProtocol,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodeProtocol = enabled) }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.VpnKey,
                title = "显示安全层",
                subtitle = "",
                checked = settings.showNodeSecurity,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodeSecurity = enabled) }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Route,
                title = "显示传输方式",
                subtitle = "",
                checked = settings.showNodeTransport,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodeTransport = enabled) }
                }
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Memory,
                title = "显示核心",
                subtitle = "",
                checked = settings.showNodeCore,
                onCheckedChange = { enabled ->
                    updateGlobalSettings { copy(showNodeCore = enabled) }
                }
            )

            SettingsListSectionHeader("配色")
            val monetSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            val isDarkTheme = isSystemInDarkTheme()
            val useMonetColors = settings.monetEnabled && monetSupported
            val monetSwatchColor = when {
                !monetSupported -> MaterialTheme.colorScheme.outline
                isDarkTheme -> dynamicDarkColorScheme(context).primary
                else -> dynamicLightColorScheme(context).primary
            }
            val monochromeSwatchColor = if (isDarkTheme) Color(0xFFC0C0C0) else Color.Black
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                SkinColorOption(
                    name = "莫奈取色",
                    color = monetSwatchColor,
                    selected = useMonetColors,
                    enabled = monetSupported,
                    onClick = { updateGlobalSettings { copy(monetEnabled = true) } }
                )
                SkinColorOption(
                    name = "黑白配色",
                    color = monochromeSwatchColor,
                    selected = !useMonetColors,
                    onClick = { updateGlobalSettings { copy(monetEnabled = false) } }
                )
            }
        }
    }
}

private fun SkinSettings.withHomeTestStageVisible(
    stage: SpeedTestStage,
    visible: Boolean
): SkinSettings = copy(
    homeTestDisplayStages = SpeedTestStage.entries.filter { candidate ->
        if (candidate == stage) visible else candidate in homeTestDisplayStages
    }
)
