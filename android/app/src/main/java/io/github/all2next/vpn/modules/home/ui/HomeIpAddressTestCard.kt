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
import androidx.compose.runtime.key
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
import io.github.all2next.vpn.modules.home.data.IpMetadata
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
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
        val probesOff = settings.enabledProbeSources.isEmpty()
        if (state != null) AddressRow("原始", state.before, settings, metadata, probesOff = probesOff)
        if (entry != null) AddressRow("入口", entry, settings, metadata)
        if (state != null) {
            AddressRow("出口", state.after, settings, metadata, disconnected = !connected, probesOff = probesOff,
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
    probesOff: Boolean = false,
    isExit: Boolean = false,
    trailingAction: @Composable () -> Unit = {}
) {
    var showDetails by remember { mutableStateOf(false) }
    val showMetadata = settings.ipWhoIsEnabled
    val results = remember(snapshot, settings, disconnected, probesOff) {
        buildList {
            if (!disconnected && !probesOff) {
                if (settings.preferIpv6 && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
                if (settings.ipv4Enabled) addAll(snapshot.ipv4Results)
                if (!settings.preferIpv6 && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
            }
        }.filter { it.address != null }.distinctBy { it.normalizedAddress }
    }
    val status = when {
        probesOff -> "未启用 IP 探针"
        disconnected -> "未连接"
        snapshot.status == IpAddressDetectionStatus.CHECKING -> "检测中"
        snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> "未检测"
        snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> "检测超时"
        results.isEmpty() -> "检测失败"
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (results.isEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium)
                results.forEachIndexed { index, result ->
                    val info = result.normalizedAddress?.let { metadata[it] }
                    val previous = results.getOrNull(index - 1)?.normalizedAddress?.let { metadata[it] }
                    if (showMetadata && (index == 0 || info != previous)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val country = info?.country
                            Text(CountryCodeResolver.flagEmoji(country) ?: "🌐", fontSize = 17.sp)
                            Text(country ?: "未知", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            val provider = listOf(
                                info?.asn?.let { "AS$it" } ?: "ASN 未知",
                                info?.organization ?: "组织未知"
                            ).joinToString(" · ")
                            Text(
                                provider,
                                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        result.address.orEmpty(),
                        style = if (showMetadata) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
            trailingAction()
        }
    }
    if (showDetails) {
        IpAddressDetailsDialog(label, results, status, metadata, showMetadata,
            showIpLark = IpAddressProbeSource.IPLARK in settings.enabledProbeSources
        ) { showDetails = false }
    }
}

@Composable
private fun IpAddressDetailsDialog(
    label: String,
    results: List<IpAddressProbeResult>,
    status: String,
    metadata: Map<String, IpMetadata>,
    showMetadata: Boolean,
    showIpLark: Boolean,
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
                    val info = result.normalizedAddress?.let { metadata[it] }
                    val country = info?.country.takeIf { showMetadata }
                    val region = CountryCodeResolver.displayName(country) ?: "地区未知"
                    val flag = CountryCodeResolver.flagEmoji(country)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            listOfNotNull(if (result.address?.contains(':') == true) "IPv6" else "IPv4", flag, region.takeIf { showMetadata }, result.source).joinToString("  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("IP：${result.address.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                        val detailStyle = MaterialTheme.typography.bodyMedium
                        if (showMetadata) {
                            Text("ASN：${info?.asn?.let { "AS$it" } ?: "未知"}", style = detailStyle)
                            Text("所属组织：${info?.organization ?: "未知"}", style = detailStyle)
                            Text("数据来源：ipwho.is",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (showIpLark && IpAddressProbeSource.IPLARK.displayName in result.source.split("、")) {
                            result.normalizedAddress?.let { address ->
                                key(address) { IpLarkDetails(address) }
                            }
                        }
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
