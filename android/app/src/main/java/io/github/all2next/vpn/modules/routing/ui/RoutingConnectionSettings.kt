package io.github.all2next.vpn.modules.routing.ui

import io.github.all2next.vpn.modules.routing.application.RoutingSettingsController
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.IpAddressFamily
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListChoiceRow
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow

@Composable
internal fun DnsSettingsScreen(
    routing: RoutingSettingsController,
    onBack: () -> Unit
) {
    val dnsSettings by routing.dnsSettings.collectAsStateWithLifecycle()

    AppScreenScaffold(
        title = "DNS 设置",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsListSectionHeader("DNS 服务器")
            DnsEndpointListRow(
                icon = Icons.Outlined.Dns,
                title = "远程 DNS 地址",
                value = dnsSettings.remoteDns,
                onSave = routing::setRemoteDns
            )
            DnsEndpointListRow(
                icon = Icons.Outlined.Dns,
                title = "直连 DNS 地址",
                value = dnsSettings.directDns,
                onSave = routing::setDirectDns
            )

            SettingsListSectionHeader("解析策略")
            SettingsListChoiceRow(
                icon = Icons.Outlined.SwapHoriz,
                title = "远程域名策略",
                subtitle = dnsSettings.remoteDomainStrategy.displayName,
                options = DnsDomainStrategy.entries,
                selected = dnsSettings.remoteDomainStrategy,
                optionLabel = { "${it.displayName}（${it.configValue}）" },
                onSelected = routing::setRemoteDnsStrategy
            )
            SettingsListChoiceRow(
                icon = Icons.Outlined.SwapHoriz,
                title = "直连域名策略",
                subtitle = dnsSettings.directDomainStrategy.displayName,
                options = DnsDomainStrategy.entries,
                selected = dnsSettings.directDomainStrategy,
                optionLabel = { "${it.displayName}（${it.configValue}）" },
                onSelected = routing::setDirectDnsStrategy
            )
            SettingsListChoiceRow(
                icon = Icons.Outlined.SwapHoriz,
                title = "服务器地址域名策略",
                subtitle = dnsSettings.serverDomainStrategy.displayName,
                options = DnsDomainStrategy.entries,
                selected = dnsSettings.serverDomainStrategy,
                optionLabel = { "${it.displayName}（${it.configValue}）" },
                onSelected = routing::setServerDnsStrategy
            )

            SettingsListSectionHeader("DNS 路由")
            SettingsListSwitchRow(
                icon = Icons.Outlined.Route,
                title = "启用 DNS 路由",
                subtitle = "使用直连 DNS 解析绕过路由中的 domains。注意潜在的 DNS 泄漏。",
                checked = dnsSettings.dnsRoutingEnabled,
                onCheckedChange = routing::setDnsRoutingEnabled
            )
            SettingsListSwitchRow(
                icon = Icons.Outlined.Memory,
                title = "启用 FakeDNS",
                subtitle = "代理停止后，其他应用可能需要重新启动才能恢复网络连接。",
                checked = dnsSettings.fakeDnsEnabled,
                onCheckedChange = routing::setFakeDnsEnabled
            )
            Text(
                text = "DNS 请求由代理服务接管并处理。IP 协议设置会影响未单独指定策略时的 DNS 地址选择。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DnsEndpointListRow(
    icon: ImageVector,
    title: String,
    value: String,
    onSave: (String) -> Unit
) {
    var editing by rememberSaveable { mutableStateOf(false) }

    SettingsListRow(
        icon = icon,
        title = title,
        subtitle = value,
        onClick = { editing = true }
    )

    if (editing) {
        DnsEndpointEditDialog(
            title = title,
            value = value,
            onDismiss = { editing = false },
            onSave = onSave
        )
    }
}

@Composable
private fun DnsEndpointEditDialog(
    title: String,
    value: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var input by rememberSaveable(value) { mutableStateOf(value) }
    val normalizedValue = DnsSettings.normalizeServerList(input)

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "支持 UDP、TCP、TLS 或 HTTPS 地址；多个 DNS 地址可分行填写。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("DNS 地址") },
                    supportingText = {
                        Text(
                            if (normalizedValue == null) {
                                "请填写有效的 DNS 地址和端口。"
                            } else {
                                "每行一个地址，# 开头的行为注释。"
                            }
                        )
                    },
                    isError = normalizedValue == null,
                    minLines = 2,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = normalizedValue != null,
                onClick = {
                    normalizedValue?.let(onSave)
                    onDismiss()
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
