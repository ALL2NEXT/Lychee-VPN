package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListChoiceRow
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun CoreSettingsScreen(
    coreSettingsFlow: StateFlow<ProtocolCoreSettings>,
    onCoreChanged: (NodeType, CoreSelectionMode) -> Unit,
    vpnInboundContent: @Composable () -> Unit,
    onBack: () -> Unit
) {
    val protocolCoreSettings by coreSettingsFlow.collectAsStateWithLifecycle()

    AppScreenScaffold(
        title = "核心设置",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsListSectionHeader("按协议选择核心")
            Text(
                text = "可为支持的协议选择核心。自动模式优先使用 sing-box，根据节点兼容性选择核心。XHTTP、VLESS encryption 等扩展会使用 Xray，不支持的扩展参数会在连接前提示。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
            ProtocolCoreSettings.DISPLAY_PROTOCOLS.forEach { nodeType ->
                ProtocolCoreListRow(
                    nodeType = nodeType,
                    selectedMode = protocolCoreSettings.selectionModeFor(nodeType),
                    availableCores = CoreBackends.registry.availableFor(nodeType),
                    onSelected = { mode -> onCoreChanged(nodeType, mode) }
                )
            }

            SettingsListSectionHeader("VPN 入站")
            vpnInboundContent()

            SettingsListSectionHeader("内核信息")
            SettingsListRow(
                icon = Icons.Outlined.Memory,
                title = "sing-box",
                subtitle = "版本 ${BuildConfig.SING_BOX_CORE_VERSION}"
            )
            SettingsListRow(
                icon = Icons.Outlined.Memory,
                title = "Xray",
                subtitle = "版本 ${BuildConfig.XRAY_CORE_VERSION}"
            )
        }
    }
}

@Composable
private fun ProtocolCoreListRow(
    nodeType: NodeType,
    selectedMode: CoreSelectionMode,
    availableCores: List<ProxyCore>,
    onSelected: (CoreSelectionMode) -> Unit
) {
    val subtitle = when {
        availableCores.isEmpty() -> "当前版本没有可用核心"
        availableCores.size == 1 -> "仅支持 ${availableCores.single().displayName}"
        else -> "当前模式 ${selectedMode.displayName} · 点击切换"
    }

    if (availableCores.size > 1) {
        SettingsListChoiceRow(
            icon = nodeType.settingsIcon(),
            title = nodeType.displayName(),
            subtitle = subtitle,
            options = CoreSelectionMode.entries.filter { mode ->
                mode == CoreSelectionMode.AUTO || mode.core?.let(availableCores::contains) == true
            },
            selected = selectedMode,
            optionLabel = CoreSelectionMode::displayName,
            onSelected = onSelected
        )
    } else {
        SettingsListRow(
            icon = nodeType.settingsIcon(),
            title = nodeType.displayName(),
            subtitle = subtitle
        )
    }
}

private fun NodeType.settingsIcon(): ImageVector = when (this) {
    NodeType.VLESS,
    NodeType.VMESS,
    NodeType.TROJAN,
    NodeType.ANYTLS -> Icons.Outlined.VpnKey

    NodeType.HYSTERIA2,
    NodeType.TUIC -> Icons.Outlined.FlashOn

    NodeType.NAIVE,
    NodeType.HTTP -> Icons.Outlined.Language

    NodeType.WIREGUARD,
    NodeType.MASQUE,
    NodeType.SHADOWSOCKS,
    NodeType.SOCKS -> Icons.Outlined.Route

    NodeType.UNKNOWN -> Icons.Outlined.Memory
}

private fun NodeType.displayName(): String = when (this) {
    NodeType.VLESS -> "VLESS"
    NodeType.VMESS -> "VMess"
    NodeType.TROJAN -> "Trojan"
    NodeType.HYSTERIA2 -> "Hysteria2"
    NodeType.ANYTLS -> "AnyTLS"
    NodeType.TUIC -> "TUIC"
    NodeType.NAIVE -> "Naive"
    NodeType.WIREGUARD -> "WireGuard"
    NodeType.MASQUE -> "MASQUE"
    NodeType.SHADOWSOCKS -> "Shadowsocks"
    NodeType.SOCKS -> "SOCKS"
    NodeType.HTTP -> "HTTP"
    NodeType.UNKNOWN -> "Unknown"
}
