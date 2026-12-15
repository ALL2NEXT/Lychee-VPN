package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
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
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.util.CountryCodeResolver

@Composable
internal fun HomeAddressRows(
    state: IpAddressDetectionState?,
    entry: IpAddressSnapshot?,
    settings: IpAddressTestSettings,
    metadata: Map<String, IpMetadata>,
    connected: Boolean,
    exitAction: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (state != null) AddressRow("原始", state.before, settings, metadata)
        if (entry != null) AddressRow("入口", entry, settings, metadata, isEntry = true)
        if (state != null) {
            AddressRow("出口", state.after, settings, metadata, disconnected = !connected,
                isExit = true, trailingAction = exitAction)
        }
    }
}

@Composable
private fun AddressRow(
    label: String,
    snapshot: IpAddressSnapshot,
    settings: IpAddressTestSettings,
    metadata: Map<String, IpMetadata>,
    disconnected: Boolean = false,
    isEntry: Boolean = false,
    isExit: Boolean = false,
    trailingAction: @Composable () -> Unit = {}
) {
    var showDetails by remember { mutableStateOf(false) }
    val results = remember(snapshot, settings, disconnected) {
        buildList {
            if (!disconnected && settings.ipv4Enabled) addAll(snapshot.ipv4Results)
            if (!disconnected && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
        }.filter { it.address != null }.distinctBy { it.normalizedAddress }
    }
    // 多地址时优先展示命中 CDN 的地址，旗帜与网段始终对应同一个 IP。
    val result = results.firstOrNull { it.cdnProvider != null } ?: results.firstOrNull()
    val status = when {
        disconnected -> "未连接"
        snapshot.status == IpAddressDetectionStatus.CHECKING -> "检测中"
        snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> if (isEntry) "未选择线路" else "未检测"
        snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> "检测超时"
        result == null -> "检测失败"
        else -> "检测完成"
    }
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (isExit) colors.primaryContainer.copy(alpha = 0.55f) else colors.surfaceVariant.copy(alpha = 0.48f)
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClickLabel = "查看${label}地址详情") { showDetails = true }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (result == null) {
                        Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val info = result.normalizedAddress?.let(metadata::get)
                        val country = info?.countryCode
                        Text(CountryCodeResolver.flagEmoji(country) ?: "🌐", fontSize = 17.sp)
                        if (country != null) Text(country, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        if (info?.brand?.logo != null || (info == null && result.cdnProvider != null)) {
                            NetworkProviderIcon(info, result.cdnProvider)
                        }
                        Text(
                            info?.brand?.name ?: info?.organization ?: result.cdnProvider.orEmpty(),
                            Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    trailingAction()
                }
                if (result != null) {
                    Text(result.address.orEmpty(), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                }
            }
        }
    }
    if (showDetails) {
        IpAddressDetailsDialog(label, results, status, metadata) { showDetails = false }
    }
}

@Composable
private fun IpAddressDetailsDialog(
    label: String,
    results: List<IpAddressProbeResult>,
    status: String,
    metadata: Map<String, IpMetadata>,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    AppAlertDialog(
        contentScrolls = true,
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
                    val info = result.normalizedAddress?.let(metadata::get)
                    val country = info?.countryCode
                    val region = CountryCodeResolver.displayName(country) ?: "地区未知"
                    val flag = CountryCodeResolver.flagEmoji(country)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            listOfNotNull(if (result.address?.contains(':') == true) "IPv6" else "IPv4", flag, region, result.source).joinToString("  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("IP：${result.address.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                        val detailStyle = MaterialTheme.typography.bodyMedium
                        Text("ASN：${info?.asn?.let { "AS$it" } ?: "未知"}", style = detailStyle)
                        Text("所属组织：${info?.organization ?: "未知"}", style = detailStyle)
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NetworkProviderIcon(info, result.cdnProvider)
                            Text("网络品牌：${info?.brand?.name ?: "未收录"}", style = detailStyle)
                        }
                        Text("组织类型：${info?.brand?.kind?.label ?: "未知"}", style = detailStyle)
                        info?.cloudSource?.let { Text("云服务网段：$it", style = detailStyle) }
                        Text("CDN：${result.cdnLabel()}", style = detailStyle)
                        val sources = listOfNotNull(
                            info?.countrySource?.let { "地区 $it" },
                            info?.asnSource?.let { "ASN $it" },
                            info?.organizationSource?.takeIf { it != info.asnSource }?.let { "组织 $it" },
                            info?.brandSource?.let { "品牌 $it" },
                            "本地 CDN 网段库".takeIf { result.cdnRangesAvailable }
                        )
                        if (sources.isNotEmpty()) Text("数据来源：${sources.joinToString(" · ")}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { clipboard.setText(AnnotatedString(result.address.orEmpty())) }) {
                            Text("复制地址")
                        }
                    }
                }
            }
        },
        confirmButton = { DialogAction(onClick = onDismiss) { Text("关闭") } }
    )
}
