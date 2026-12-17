package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import kotlin.math.roundToInt

@Composable
internal fun IpAddressTestSettingsEditorContent(
    entry: Boolean,
    settings: IpAddressTestSettings,
    modifier: Modifier = Modifier,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    var timeoutSeconds by remember(settings.timeoutSeconds) {
        mutableFloatStateOf(settings.timeoutSeconds.toFloat())
    }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        SettingsListSectionHeader("地址类型（入口和出口共用）")
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "检测 IPv4",
            subtitle = "",
            checked = settings.ipv4Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv4Enabled(enabled))
            }
        )
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "检测 IPv6",
            subtitle = "",
            checked = settings.ipv6Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv6Enabled(enabled))
            }
        )

        if (!entry) {
            SettingsListSectionHeader("检测来源")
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

        SettingsListSectionHeader("超时（入口和出口共用）")
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("单个探针超时：${timeoutSeconds.roundToInt()} 秒")
            Slider(
                value = timeoutSeconds,
                onValueChange = { timeoutSeconds = it },
                valueRange = IpAddressTestSettings.MIN_TIMEOUT_SECONDS.toFloat()..
                    IpAddressTestSettings.MAX_TIMEOUT_SECONDS.toFloat(),
                steps = IpAddressTestSettings.MAX_TIMEOUT_SECONDS -
                    IpAddressTestSettings.MIN_TIMEOUT_SECONDS - 1,
                onValueChangeFinished = {
                    onSettingsChange(
                        settings.copy(timeoutSeconds = timeoutSeconds.roundToInt()).normalized()
                    )
                }
            )
        }
    }
}
