package io.github.all2next.vpn.modules.connection.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.ui.components.SettingsListChoiceRow
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun VpnInboundSettingsContent(
    settingsFlow: StateFlow<VpnInboundSettings>,
    vpnStateFlow: StateFlow<VpnState>,
    onModeSelected: (ProxyCore, VpnInboundMode) -> Unit
) {
    val settings by settingsFlow.collectAsStateWithLifecycle()
    val vpnState by vpnStateFlow.collectAsStateWithLifecycle()
    val enabled = vpnState == VpnState.CONNECTED || vpnState == VpnState.DISCONNECTED

    ProxyCore.entries.forEach { core ->
        val selected = settings.modeFor(core)
        SettingsListChoiceRow(
            icon = Icons.Outlined.Lan,
            title = core.displayName,
            subtitle = selected.presentation.summary,
            options = VpnInboundMode.entries.filter { it.supports(core) },
            selected = selected,
            optionLabel = VpnInboundMode::displayName,
            optionSubtitle = { it.presentation.description },
            enabled = enabled,
            onSelected = { onModeSelected(core, it) }
        )
    }
}
