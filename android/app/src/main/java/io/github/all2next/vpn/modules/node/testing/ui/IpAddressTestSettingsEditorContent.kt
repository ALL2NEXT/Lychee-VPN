package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.MaterialTheme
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
        SettingsListSectionHeader(if (entry) "入口检测" else "出口检测")
        Text(
            if (entry) "读取当前线路的服务器地址，域名通过物理网络解析。按 IP 查询地区并匹配本地 CDN 网段，未命中不代表未使用 CDN。"
            else "每次检测同时显示出口 IP、所属地区和 CDN 检测结果。CDN 检测仅匹配本地 Cloudflare（CF）网段，未命中不排除其他 CDN。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SettingsListSectionHeader("地址类型（入口和出口共用）")
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "检测 IPv4",
            subtitle = "显示 IPv4 检测结果",
            checked = settings.ipv4Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv4Enabled(enabled))
            }
        )
        SettingsListSwitchRow(
            icon = Icons.Outlined.Public,
            title = "检测 IPv6",
            subtitle = "显示 IPv6 检测结果",
            checked = settings.ipv6Enabled,
            onCheckedChange = { enabled ->
                onSettingsChange(settings.withIpv6Enabled(enabled))
            }
        )

        if (!entry) {
            SettingsListSectionHeader("检测来源")
            IpAddressProbeSource.entries.forEach { source ->
                val description = when (source) {
                    IpAddressProbeSource.IPIFY -> "ipify 公共地址查询服务"
                    IpAddressProbeSource.IPLARK -> "IPLark 多线路出口查询服务"
                    IpAddressProbeSource.ICANHAZIP -> "icanhazip 公共地址查询服务"
                }
                SettingsListSwitchRow(
                    icon = Icons.Outlined.Public,
                    title = source.displayName,
                    subtitle = description,
                    checked = source in settings.enabledProbeSources,
                    onCheckedChange = { enabled ->
                        onSettingsChange(settings.withProbeSourceEnabled(source, enabled))
                    }
                )
            }
            Text(
                text = "每个已启用的来源会分别查询所选地址类型；关闭最后一个来源或地址类型后会保留至少一个可用选项。",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
            Text(
                "范围 ${IpAddressTestSettings.MIN_TIMEOUT_SECONDS}–${IpAddressTestSettings.MAX_TIMEOUT_SECONDS} 秒。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
