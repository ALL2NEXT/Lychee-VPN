package io.github.all2next.vpn.modules.node.testing.ui

import io.github.all2next.vpn.shared.model.IpLookupSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow

@Composable
internal fun IpAddressTestSettingsEditorContent(
    entry: Boolean,
    settings: IpAddressTestSettings,
    modifier: Modifier = Modifier,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SettingsListSectionHeader("IP 地址检测")
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "IPv4（入口和出口共用）",
            subtitle = "",
            checked = settings.ipv4Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv4Enabled(enabled))
            }
        )
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "IPv6（入口和出口共用）",
            subtitle = "",
            checked = settings.ipv6Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv6Enabled(enabled))
            }
        )

        if (!entry) {
            IpAddressProbeSource.entries.forEach { source ->
                SettingsListSwitchRow(
                    icon = Icons.Outlined.Public,
                    title = source.displayName,
                    subtitle = "",
                    checked = source in settings.enabledProbeSources,
                    onCheckedChange = { enabled ->
                        onSettingsChange(settings.withProbeSourceEnabled(source, enabled))
                    }
                )
            }
        }

        SliderInput(
            "超时（入口和出口共用）",
            settings.timeoutSeconds * 1_000L,
            IpAddressTestSettings.MIN_TIMEOUT_SECONDS * 1_000L..
                IpAddressTestSettings.MAX_TIMEOUT_SECONDS * 1_000L step 1_000L
        ) { value ->
            onSettingsChange(settings.copy(timeoutSeconds = (value / 1_000L).toInt()))
        }

        val fields = if (entry) settings.entry else settings.exit
        fun update(value: IpLookupSettings) {
            onSettingsChange(if (entry) settings.copy(entry = value) else settings.copy(exit = value))
        }
        SettingsListSectionHeader("地区检测")
        SettingsListSwitchRow(Icons.Outlined.Public, "识别国家或地区", "", fields.region) {
            update(fields.copy(region = it))
        }
        SettingsListSectionHeader("CDN 检测")
        SettingsListSwitchRow(Icons.Outlined.Public, "匹配本地 CDN 网段", "", fields.cdn) {
            update(fields.copy(cdn = it))
        }
        SettingsListSectionHeader("ASN 及厂商检测")
        SettingsListSwitchRow(Icons.Outlined.Public, "识别 ASN、组织及网络厂商", "", fields.asn) {
            update(fields.copy(asn = it))
        }
    }
}
