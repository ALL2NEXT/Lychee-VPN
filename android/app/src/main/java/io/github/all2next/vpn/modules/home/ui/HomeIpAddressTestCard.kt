package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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

/** 扁平展示连接前后的地址对照，每个结果都对应各自的网络路径。 */
@Composable
internal fun HomeIpAddressTestCard(
    state: IpAddressDetectionState,
    settings: IpAddressTestSettings,
    countryCodes: Map<String, String>,
    modifier: Modifier = Modifier
) {
    var selectedDetails by remember { mutableStateOf<IpDetailsRequest?>(null) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(Modifier.width(42.dp))
            Text("连接前", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("→", modifier = Modifier.width(26.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary)
            Text("连接后", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (settings.ipv4Enabled) {
            IpFamilyComparisonRow(
                family = "IPv4", before = state.before, after = state.after,
                ipv6 = false, countryCodes = countryCodes,
                onBeforeClick = { selectedDetails = IpDetailsRequest("IPv4", "连接前", state.before, false) },
                onAfterClick = { selectedDetails = IpDetailsRequest("IPv4", "连接后", state.after, false) }
            )
        }
        if (settings.ipv4Enabled && settings.ipv6Enabled) {
            androidx.compose.material3.HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), thickness = 0.5.dp
            )
        }
        if (settings.ipv6Enabled) {
            IpFamilyComparisonRow(
                family = "IPv6", before = state.before, after = state.after,
                ipv6 = true, countryCodes = countryCodes,
                onBeforeClick = { selectedDetails = IpDetailsRequest("IPv6", "连接前", state.before, true) },
                onAfterClick = { selectedDetails = IpDetailsRequest("IPv6", "连接后", state.after, true) }
            )
        }
        if (!settings.ipv4Enabled && !settings.ipv6Enabled) {
            Text("IPv4 与 IPv6 检测均已关闭", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    selectedDetails?.let { request ->
        IpAddressDetailsDialog(
            request = request,
            countryCodes = countryCodes,
            onDismiss = { selectedDetails = null }
        )
    }
}

@Composable
private fun IpFamilyComparisonRow(
    family: String,
    before: IpAddressSnapshot,
    after: IpAddressSnapshot,
    ipv6: Boolean,
    countryCodes: Map<String, String>,
    onBeforeClick: () -> Unit,
    onAfterClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            family,
            modifier = Modifier.width(42.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        IpAddressSummaryCell(
            snapshot = before, ipv6 = ipv6, countryCodes = countryCodes,
            modifier = Modifier.weight(1f), onClick = onBeforeClick
        )
        Text(
            "→", modifier = Modifier.width(26.dp), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        IpAddressSummaryCell(
            snapshot = after, ipv6 = ipv6, countryCodes = countryCodes,
            modifier = Modifier.weight(1f), onClick = onAfterClick
        )
    }
}

@Composable
private fun IpAddressSummaryCell(
    snapshot: IpAddressSnapshot,
    ipv6: Boolean,
    countryCodes: Map<String, String>,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val results = remember(snapshot, ipv6) { snapshot.familyResults(ipv6).uniqueAddresses() }
    Column(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 3.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        when {
            snapshot.status == IpAddressDetectionStatus.CHECKING -> IpPlaceholder("检测中")
            snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> IpPlaceholder("未检测")
            snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> IpPlaceholder("连接前未取得")
            results.isEmpty() -> IpPlaceholder(
                if (snapshot.familyResults(ipv6).isNotEmpty() || snapshot.status == IpAddressDetectionStatus.FAILED) {
                    "检测失败"
                } else {
                    "无可用探针"
                }
            )
            else -> {
                val result = results.first()
                val region = result.normalizedAddress?.let(countryCodes::get)
                val flag = CountryCodeResolver.flagEmoji(region)
                val name = CountryCodeResolver.displayName(region) ?: "地区未知"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (flag != null) Text(flag, fontSize = 14.sp, maxLines = 1)
                    Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (results.size > 1) {
                        Text("+${results.size - 1}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary, maxLines = 1)
                    }
                }
                Text(
                    result.address.orEmpty(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun IpPlaceholder(value: String) {
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun IpAddressDetailsDialog(
    request: IpDetailsRequest,
    countryCodes: Map<String, String>,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val results = request.snapshot.familyResults(request.ipv6).uniqueAddresses()
    val rawFamilyResults = request.snapshot.familyResults(request.ipv6)
    val status = when {
        request.snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> "尚未检测"
        request.snapshot.status == IpAddressDetectionStatus.CHECKING -> "正在检测"
        request.snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> "连接前检测未及时完成"
        results.isEmpty() && rawFamilyResults.isNotEmpty() -> "该地址族检测失败"
        results.isEmpty() && request.snapshot.status == IpAddressDetectionStatus.FAILED -> "检测失败"
        results.isEmpty() -> "该地址族没有可用探针"
        else -> "检测完成"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${request.family} · ${request.side}") },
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
                            listOfNotNull(flag, region, result.source).joinToString("  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(result.address.orEmpty(), style = MaterialTheme.typography.bodyMedium)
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

private data class IpDetailsRequest(
    val family: String,
    val side: String,
    val snapshot: IpAddressSnapshot,
    val ipv6: Boolean
)

private fun IpAddressSnapshot.familyResults(ipv6: Boolean): List<IpAddressProbeResult> =
    if (ipv6) ipv6Results else ipv4Results

private fun List<IpAddressProbeResult>.uniqueAddresses(): List<IpAddressProbeResult> =
    mapNotNull { result -> result.address?.let { result.normalizedAddress to result } }
        .distinctBy { it.first }
        .map { it.second }
