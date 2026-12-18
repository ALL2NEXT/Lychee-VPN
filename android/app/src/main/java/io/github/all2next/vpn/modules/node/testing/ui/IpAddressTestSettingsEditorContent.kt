package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow

@Composable
internal fun IpAddressTestSettingsEditorContent(
    editingProbes: Boolean,
    settings: IpAddressTestSettings,
    modifier: Modifier = Modifier,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (editingProbes) {
            AddressProbeSettings(settings, onSettingsChange)
            SettingsListSectionHeader("首页展示")
            SettingsListSwitchRow(Icons.Outlined.Public, "优先展示 IPv6", "", settings.preferIpv6) {
                onSettingsChange(settings.copy(preferIpv6 = it))
            }
        } else {
            IpAddressProbeSource.entries.forEach { source ->
                SettingsListSwitchRow(
                    Icons.Outlined.Public, source.displayName, "", source in settings.enabledProbeSources
                ) { enabled ->
                    onSettingsChange(settings.withProbeSourceEnabled(source, enabled))
                }
            }
            SettingsListSwitchRow(Icons.Outlined.Dns, "ipwho.is", "", settings.ipWhoIsEnabled) {
                onSettingsChange(settings.copy(ipWhoIsEnabled = it))
            }
        }
    }
}

@Composable
private fun AddressProbeSettings(
    settings: IpAddressTestSettings,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    SettingsListSectionHeader("地址类型")
    SettingsListSwitchRow(
        icon = Icons.Outlined.Public,
        title = "IPv4",
        subtitle = "",
        checked = settings.ipv4Enabled,
        onCheckedChange = { enabled ->
            onSettingsChange(settings.withIpv4Enabled(enabled))
        }
    )
    SettingsListSwitchRow(
        icon = Icons.Outlined.Public,
        title = "IPv6",
        subtitle = "",
        checked = settings.ipv6Enabled,
        onCheckedChange = { enabled ->
            onSettingsChange(settings.withIpv6Enabled(enabled))
        }
    )

    SliderInput(
        "超时",
        settings.timeoutSeconds * 1_000L,
        IpAddressTestSettings.MIN_TIMEOUT_SECONDS * 1_000L..
            IpAddressTestSettings.MAX_TIMEOUT_SECONDS * 1_000L step 1_000L
    ) { value ->
        onSettingsChange(settings.copy(timeoutSeconds = (value / 1_000L).toInt()))
    }
}
