package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.util.CountryCodeResolver

@Composable
internal fun HomeAddressRows(
    state: IpAddressDetectionState?,
    entry: IpAddressSnapshot?,
    settings: IpAddressTestSettings,
    countryCodes: Map<String, String>,
    connected: Boolean
) {
    if (state != null) AddressRow("原始", state.before, settings, countryCodes)
    if (entry != null) AddressRow("入口", entry, settings, countryCodes, isEntry = true)
    if (state != null) AddressRow("出口", state.after, settings, countryCodes, disconnected = !connected)
}

@Composable
private fun AddressRow(
    label: String,
    snapshot: IpAddressSnapshot,
    settings: IpAddressTestSettings,
    countryCodes: Map<String, String>,
    disconnected: Boolean = false,
    isEntry: Boolean = false
) {
    var showDetails by remember { mutableStateOf(false) }
    val results = remember(snapshot, settings, disconnected) {
        buildList {
            if (!disconnected && settings.ipv4Enabled) addAll(snapshot.ipv4Results)
            if (!disconnected && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
        }.filter { it.address != null }.distinctBy { it.normalizedAddress }
    }
    // 多地址入口优先展示命中 CDN 的地址，旗帜与网段始终对应同一个 IP。
    val result = results.firstOrNull { it.cdnProvider != null } ?: results.firstOrNull()
    val status = when {
        disconnected -> "未连接"
        snapshot.status == IpAddressDetectionStatus.CHECKING -> "检测中"
        snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> if (isEntry) "未选择线路" else "未检测"
        snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> "检测超时"
        result == null -> "检测失败"
        else -> "检测完成"
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "查看${label}地址详情") { showDetails = true }
            .heightIn(min = 42.dp).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        if (result == null) {
            Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val country = result.normalizedAddress?.let(countryCodes::get)
            Text(CountryCodeResolver.flagEmoji(country) ?: "🌐", fontSize = 17.sp)
            Text(
                result.address.orEmpty(), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                if (isEntry) result.entryCdnLabel() else when (result.cloudflare) {
                    true -> "CF 命中"
                    false -> "CF 未命中"
                    null -> "CF 未知"
                },
                style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = if (result.cloudflare == true || result.cdnProvider != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (showDetails) {
        IpAddressDetailsDialog(label, results, status, countryCodes, isEntry) { showDetails = false }
    }
}

private fun IpAddressProbeResult.entryCdnLabel() =
    cdnProvider ?: if (cloudflare == null) "网段库不可用" else "CDN 未命中"

@Composable
private fun IpAddressDetailsDialog(
    label: String,
    results: List<IpAddressProbeResult>,
    status: String,
    countryCodes: Map<String, String>,
    isEntry: Boolean,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${label}地址详情") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(status, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (results.isEmpty()) Text("没有可显示的 IP 地址。", style = MaterialTheme.typography.bodyMedium)
                results.forEach { result ->
                    val country = result.normalizedAddress?.let(countryCodes::get)
                    val region = CountryCodeResolver.displayName(country) ?: "地区未知"
                    val flag = CountryCodeResolver.flagEmoji(country)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            listOfNotNull(if (result.address?.contains(':') == true) "IPv6" else "IPv4", flag, region, result.source).joinToString("  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("IP：${result.address.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                        val cdn = if (isEntry) result.entryCdnLabel() else when (result.cloudflare) {
                            true -> "命中 Cloudflare 网段"
                            false -> "未命中 Cloudflare 网段"
                            null -> "网段库不可用"
                        }
                        Text("CDN：$cdn", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { clipboard.setText(AnnotatedString(result.address.orEmpty())) }) {
                            Text("复制地址")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
