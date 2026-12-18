package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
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
import io.github.all2next.vpn.modules.home.data.IpMetadata
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.util.CountryCodeResolver

@Composable
internal fun HomeAddressRows(
    state: IpAddressDetectionState?,
    entry: IpAddressSnapshot?,
    settings: IpAddressTestSettings,
    metadata: Map<String, IpMetadata>,
    exitMetadata: Map<String, IpMetadata>,
    connected: Boolean,
    exitAction: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (state != null) AddressRow("原始", state.before, settings, metadata)
        if (entry != null) AddressRow("入口", entry, settings, metadata)
        if (state != null) {
            AddressRow("出口", state.after, settings, exitMetadata, disconnected = !connected,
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
    isExit: Boolean = false,
    trailingAction: @Composable () -> Unit = {}
) {
    var showDetails by remember { mutableStateOf(false) }
    val results = remember(snapshot, settings, disconnected) {
        buildList {
            if (!disconnected) {
                if (settings.preferIpv6 && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
                if (settings.ipv4Enabled) addAll(snapshot.ipv4Results)
                if (!settings.preferIpv6 && settings.ipv6Enabled) addAll(snapshot.ipv6Results)
            }
        }.filter { it.address != null }.distinctBy { it.normalizedAddress }
    }
    val status = when {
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
                    if (isExit) {
                        if (index > 0) HorizontalDivider(
                            Modifier.padding(vertical = 4.dp), color = colors.outlineVariant
                        )
                        ExitAddress(result.address.orEmpty(), info)
                        return@forEachIndexed
                    }
                    val previous = results.getOrNull(index - 1)?.normalizedAddress?.let { metadata[it] }
                    if (index == 0 || info != previous) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val country = info?.country
                            Text(CountryCodeResolver.flagEmoji(country) ?: "🌐", fontSize = 17.sp)
                            Text(country ?: "未知", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            val provider = listOfNotNull(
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
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
            trailingAction()
        }
    }
    if (showDetails) {
        IpAddressDetailsDialog(label, results, status, metadata,
            showIpLark = isExit
        ) { showDetails = false }
    }
}

internal data class ExitAttributes(
    val type: String?,
    val origin: String?,
    val proxy: String?,
    val score: Int?
) {
    fun title(country: String?) = origin ?: country ?: "未知"
    val tags get() = listOfNotNull(type, proxy).distinct()
}

private val exitType = Regex("""(?:家庭宽带|家庭住宅|住宅|家宽|数据中心|机房|商宽|商业宽带|移动网络|移动数据|蜂窝网络|企业专线|教育网|托管|IDC|ISP)(?:型)?(?:\s*IP)?""", RegexOption.IGNORE_CASE)
private val exitOrigin = Regex("""(?:非原生|原生|广播|非广播)(?:\s*IP)?(?:\s*(?:\(\s*[A-Z]{2}\s*\)|（\s*[A-Z]{2}\s*）))?""", RegexOption.IGNORE_CASE)
private val exitScore = Regex("""(\d{1,3})(?:\s*/\s*100)?""")

internal fun exitAttributes(fields: Map<String, String>): ExitAttributes {
    fun value(key: String) = fields[key]?.trim()?.takeUnless {
        it.isBlank() || it in setOf("-", "--", "未知", "暂无", "未检测", "检测中", "N/A")
    }
    val labels = listOfNotNull(value("标签"), value("使用场景"))
        .flatMap { it.split('·', '，', ',', '|', '、', '\n') }.map(String::trim)
    val type = labels.firstNotNullOfOrNull { exitType.matchEntire(it)?.value }
    val origin = labels.filter(exitOrigin::matches).maxByOrNull { '(' in it || '（' in it }
    val proxy = when (val raw = value("代理检测")) {
        "已开启代理/VPN" -> "代理/VPN"
        "是" -> "是代理"
        "否" -> "非代理"
        else -> raw
    }
    val score = value("IP评分")?.let { exitScore.matchEntire(it) }
        ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it <= 100 }
    return ExitAttributes(type, origin, proxy, score)
}

@Composable
private fun ExitAddress(address: String, info: IpMetadata?) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val attributes = remember(info) { exitAttributes(info?.ipLarkFields.orEmpty()) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(CountryCodeResolver.flagEmoji(info?.country) ?: "🌐", fontSize = 17.sp)
        Text(attributes.title(info?.country), Modifier.weight(1f), style = typography.titleSmall)
        attributes.score?.let { score ->
            Surface(shape = RoundedCornerShape(8.dp), color = colors.primary, contentColor = colors.onPrimary) {
                Text("IP 评分 $score/100", Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    style = typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    Text(address, style = typography.bodyMedium, color = colors.onSurface)
    val tags = attributes.tags
    if (tags.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            tags.forEach { tag ->
                Surface(shape = RoundedCornerShape(5.dp), color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurfaceVariant) {
                    Text(tag, Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    val provider = listOfNotNull(info?.asn?.let { "AS$it" }, info?.organization?.trim()?.ifBlank { null })
        .joinToString(" · ")
    if (provider.isNotEmpty()) {
        Text(provider, style = typography.labelMedium, color = colors.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun IpAddressDetailsDialog(
    label: String,
    results: List<IpAddressProbeResult>,
    status: String,
    metadata: Map<String, IpMetadata>,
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
                    val country = info?.country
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
                        if (showIpLark) {
                            Text("IPLark", style = MaterialTheme.typography.labelSmall)
                            val fields = info?.ipLarkFields.orEmpty()
                            if (fields.isEmpty()) Text("暂无网页数据", style = detailStyle)
                            fields.forEach { (name, value) -> Text("$name：$value", style = detailStyle) }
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
