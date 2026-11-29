package io.github.HanJason233.chimera.feature.settings.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.shared.model.IpAddressFamily
import io.github.HanJason233.chimera.shared.model.IpFamilyRoutingSettings
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun RoutingConnectionSettings(
    ipFamilySettingsFlow: StateFlow<IpFamilyRoutingSettings>,
    onIpFamilyEnabled: (IpAddressFamily, Boolean) -> Unit,
    onPreferredIpFamilyChanged: (IpAddressFamily) -> Unit
) {
    val ipFamilySettings by ipFamilySettingsFlow.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        RoutingSettingsSection(title = "路由设置") {
            Text(
                text = "IP 协议",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            val canSelectPriority = ipFamilySettings.ipv4Enabled && ipFamilySettings.ipv6Enabled
            IpFamilySettingRow(
                title = "IPv4",
                enabled = ipFamilySettings.ipv4Enabled,
                preferred = ipFamilySettings.preferredFamily == IpAddressFamily.IPV4,
                canToggle = ipFamilySettings.ipv6Enabled || !ipFamilySettings.ipv4Enabled,
                canSelectPriority = canSelectPriority,
                onEnabledChange = { onIpFamilyEnabled(IpAddressFamily.IPV4, it) },
                onPrioritySelected = { onPreferredIpFamilyChanged(IpAddressFamily.IPV4) }
            )
            IpFamilySettingRow(
                title = "IPv6",
                enabled = ipFamilySettings.ipv6Enabled,
                preferred = ipFamilySettings.preferredFamily == IpAddressFamily.IPV6,
                canToggle = ipFamilySettings.ipv4Enabled || !ipFamilySettings.ipv6Enabled,
                canSelectPriority = canSelectPriority,
                onEnabledChange = { onIpFamilyEnabled(IpAddressFamily.IPV6, it) },
                onPrioritySelected = { onPreferredIpFamilyChanged(IpAddressFamily.IPV6) }
            )
            Text(
                text = "双栈时可选择优先协议；只启用一种时自动使用该协议。至少保留一种协议开启。" +
                    "关闭后，该类型流量不会进入 ${AppConfig.BRAND_NAME}，可能改走当前网络。",
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        RoutingSettingsSection(title = "嗅探") {
            RoutingSettingsRuleText("识别 HTTP、TLS、QUIC 等流量的目标域名信息，嗅探结果用于恢复目标信息并参与路由规则匹配。")
        }
    }
}

@Composable
private fun IpFamilySettingRow(
    title: String,
    enabled: Boolean,
    preferred: Boolean,
    canToggle: Boolean,
    canSelectPriority: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPrioritySelected: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.SwapHoriz,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (enabled) "纳入 VPN 路由" else "不经 ${AppConfig.BRAND_NAME}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "优先",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            RadioButton(
                selected = preferred,
                onClick = if (canSelectPriority) onPrioritySelected else null,
                enabled = canSelectPriority,
                modifier = Modifier.semantics { contentDescription = "优先 $title" }
            )
            Switch(
                checked = enabled,
                onCheckedChange = onEnabledChange,
                enabled = canToggle,
                modifier = Modifier
                    .padding(start = 4.dp, end = 4.dp)
                    .semantics { contentDescription = "启用 $title 路由" }
            )
        }
    }
}

@Composable
private fun RoutingSettingsSection(
    title: String,
    collapsible: Boolean = false,
    initiallyExpanded: Boolean = true,
    content: @Composable () -> Unit
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (collapsible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Icon(
                    imageVector = if (expanded) {
                        Icons.Default.KeyboardArrowUp
                    } else {
                        Icons.Default.KeyboardArrowDown
                    },
                    contentDescription = if (expanded) "折叠$title" else "展开$title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) content()
        } else {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}

@Composable
private fun RoutingSettingsRuleText(text: String) {
    Text(
        text = "• $text",
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurface
    )
}
