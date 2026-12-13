package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import io.github.all2next.vpn.shared.model.SpeedTestCategory
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.UnlockTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import io.github.all2next.vpn.modules.node.api.LinkTypeTestResult
import io.github.all2next.vpn.modules.node.api.LinkTypeTestState
import io.github.all2next.vpn.modules.node.api.LinkIpAddress
import java.util.Locale

@Composable
internal fun HomeSelectionCard(
    name: String,
    groupType: String,
    node: Node?,
    vpnState: VpnState,
    autoSelect: Boolean,
    canChangeMode: Boolean,
    onAutoSelectChange: (Boolean) -> Unit,
    showSelectedGroup: Boolean = true,
    showSelectedNode: Boolean = true,
    onGroupSwitchClick: () -> Unit,
    onNodeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .toggleable(autoSelect, enabled = canChangeMode, role = Role.Switch, onValueChange = onAutoSelectChange)
                .heightIn(min = 54.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("自动优选线路", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = autoSelect, enabled = canChangeMode, onCheckedChange = null)
        }
        if (showSelectedGroup || showSelectedNode) {
            HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        if (showSelectedGroup) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onGroupSwitchClick)
                    .heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("分组", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(groupType, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (showSelectedGroup && showSelectedNode) {
            HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        if (showSelectedNode) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onNodeClick)
                    .heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(if (vpnState == VpnState.CONNECTED) "当前线路" else "线路", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = when {
                        autoSelect && vpnState == VpnState.DISCONNECTED -> "连接时自动优选"
                        autoSelect && vpnState == VpnState.PREPARING -> "正在准备连接"
                        node != null -> "${node.getRegionMarker()} ${node.getDisplayName()}"
                        else -> "未选择线路"
                    },
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun HomeTestsCard(
    viewModel: HomeViewModel,
    displayStages: List<SpeedTestStage>,
    showExit: Boolean,
    vpnState: VpnState,
    running: Boolean
) {
    val node by viewModel.homeTestNode.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val ipTestState by viewModel.unlockTestState.collectAsStateWithLifecycle()
    val linkTypeResult by viewModel.linkTypeTestResult.collectAsStateWithLifecycle()
    val progress by viewModel.speedTestProgress.collectAsStateWithLifecycle()
    var detailsDialog by remember { mutableStateOf<HomeTestDetails?>(null) }
    val linkStages = displayStages.filter { it.category == SpeedTestCategory.LINK_QUALITY }
    val ipStages = displayStages.filter { it.category == SpeedTestCategory.IP_QUALITY }
    val canStart = !running && (vpnState == VpnState.CONNECTED || vpnState == VpnState.DISCONNECTED)
    val tcping = node?.tcpingLatency ?: -1
    val urlTest = node?.urlTestLatency ?: -1
    val progressStage = progress?.stage
    val isLinkTypeTesting = linkTypeResult.state == LinkTypeTestState.TESTING ||
        (isTesting && (progressStage == "第 4 项链路类型检测" || progressStage == "第 4、5 项筛选线路"))
    val isUnlockTesting = ipTestState.isRunning ||
        ipTestState.items.any { it.state == UnlockTestState.TESTING } ||
        (isTesting && (progressStage == "第 5 项流媒体与 AI 解锁检测" || progressStage == "第 4、5 项筛选线路"))
    val linkTypeColor = when (linkTypeResult.state) {
        LinkTypeTestState.ERROR, LinkTypeTestState.NOT_CONNECTED -> MaterialTheme.colorScheme.error
        LinkTypeTestState.TESTING, LinkTypeTestState.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    val unlockSummary = if (ipTestState.items.isEmpty()) {
        "未测"
    } else {
        ipTestState.items.count { it.state == UnlockTestState.UNLOCKED }.toString() +
            "/" + ipTestState.items.size
    }
    val linkTypeSummary = when (linkTypeResult.state) {
        LinkTypeTestState.IDLE -> "未测"
        LinkTypeTestState.TESTING -> "检测中"
        LinkTypeTestState.DIRECT -> "直连"
        LinkTypeTestState.RELAY -> "中转"
        LinkTypeTestState.CDN_RELAY -> "CDN中转"
        LinkTypeTestState.NOT_CONNECTED -> "未连接"
        LinkTypeTestState.ERROR -> "失败"
    }
    if (displayStages.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (linkStages.isNotEmpty()) {
                QualityPanel("链路质量", Modifier.weight(1f), canStart, {
                    viewModel.startCurrentNodeDataTest(linkStages)
                }) {
                    if (SpeedTestStage.TCPING in linkStages) {
                        QualityMetric("TCPing", tcping.homeLatencyValue() + tcping.homeLatencyUnit(), tcping.latencyColor())
                    }
                    if (SpeedTestStage.URL_TEST in linkStages) {
                        QualityMetric("204", urlTest.homeLatencyValue() + urlTest.homeLatencyUnit(), urlTest.latencyColor())
                    }
                    if (SpeedTestStage.BANDWIDTH in linkStages) {
                        val speed = node?.downloadMbps ?: 0f
                        QualityMetric("带宽", if (speed > 0f) "${speed.homeSpeedValue()} Mbps" else "未测")
                    }
                }
            }
            if (ipStages.isNotEmpty() || showExit) {
                QualityPanel("IP 质量", Modifier.weight(1f), canStart,
                    if (ipStages.isEmpty()) null else ({ viewModel.startCurrentNodeDataTest(ipStages) })
                ) {
                    if (SpeedTestStage.LINK_TYPE in ipStages) {
                        QualityMetric("类型", if (isLinkTypeTesting) "检测中" else linkTypeSummary, linkTypeColor) {
                            detailsDialog = HomeTestDetails.LINK_TYPE
                        }
                    }
                    if (SpeedTestStage.IP_QUALITY in ipStages) {
                        QualityMetric("解锁", if (isUnlockTesting) "检测中" else unlockSummary, MaterialTheme.colorScheme.primary) {
                            detailsDialog = HomeTestDetails.UNLOCK
                        }
                    }
                    if (showExit) {
                        val state by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
                        val countries by viewModel.ipCountryCodes.collectAsStateWithLifecycle()
                        val snapshot = state.after
                        val country = (snapshot.ipv4Results + snapshot.ipv6Results)
                            .firstNotNullOfOrNull { it.normalizedAddress?.let(countries::get) }
                        val exit = when {
                            vpnState != VpnState.CONNECTED -> "未连接"
                            snapshot.status == IpAddressDetectionStatus.CHECKING -> "检测中"
                            snapshot.status == IpAddressDetectionStatus.COMPLETE ->
                                CountryCodeResolver.displayName(country) ?: "地区未知"
                            snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> "未测"
                            else -> "检测失败"
                        }
                        QualityMetric("出口", exit)
                    }
                }
            }
        }
    }
    if (running) {
        val current = progress
        val count = if (current != null && current.total > 0) " · ${current.completed}/${current.total}" else ""
        Text((current?.stage ?: "检测中") + count, style = MaterialTheme.typography.bodySmall)
        if (current != null && current.total > 0) {
            LinearProgressIndicator(
                progress = { (current.completed.toFloat() / current.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }

    when (detailsDialog) {
        HomeTestDetails.LINK_TYPE -> AlertDialog(
            onDismissRequest = { detailsDialog = null },
            confirmButton = {
                TextButton(onClick = { detailsDialog = null }) { Text("关闭") }
            },
            title = { Text("链路类型详情") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when {
                        linkTypeResult.state != LinkTypeTestState.IDLE -> HomeLinkTypeDetails(linkTypeResult)
                        isLinkTypeTesting -> Text("正在检测链路类型…")
                        else -> Text("当前线路暂无链路类型检测结果。")
                    }
                }
            }
        )
        HomeTestDetails.UNLOCK -> AlertDialog(
            onDismissRequest = { detailsDialog = null },
            confirmButton = {
                TextButton(onClick = { detailsDialog = null }) { Text("关闭") }
            },
            title = { Text("解锁检测详情") },
            text = {
                if (ipTestState.items.isEmpty()) {
                    Text(if (isUnlockTesting) "正在检测流媒体与 AI 服务…" else "当前线路暂无解锁检测结果。")
                } else {
                    HomeUnlockTestDetails(
                        items = ipTestState.items,
                        isRunning = ipTestState.isRunning,
                        completedCount = ipTestState.completedCount
                    )
                }
            }
        )
        null -> Unit
    }
}

@Composable
private fun QualityPanel(
    title: String,
    modifier: Modifier,
    enabled: Boolean,
    onStart: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface).padding(bottom = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .then(if (onStart == null) Modifier else Modifier.clickable(
                    enabled = enabled, role = Role.Button, onClickLabel = "检测$title", onClick = onStart
                ))
                .heightIn(min = 44.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (onStart != null) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        }
        content()
    }
}

@Composable
private fun QualityMetric(
    label: String,
    value: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onDetails: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (onDetails == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onDetails))
            .heightIn(min = 26.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.End, color = color)
        if (onDetails != null) {
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HomeLinkTypeDetails(result: LinkTypeTestResult) {
    val color = when (result.state) {
        LinkTypeTestState.ERROR, LinkTypeTestState.NOT_CONNECTED -> MaterialTheme.colorScheme.error
        LinkTypeTestState.TESTING -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("链路类型", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (result.state == LinkTypeTestState.TESTING) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = color)
            Spacer(Modifier.width(6.dp))
        }
        Text(result.state.title, style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold, color = color)
    }
    if (result.state == LinkTypeTestState.RELAY || result.state == LinkTypeTestState.CDN_RELAY) {
        if (LinkIpAddress.parse(result.serverAddress) == null) {
            Text("中转地址：${result.serverAddress}", style = MaterialTheme.typography.bodySmall)
        }
        result.entryIps.forEach { ip ->
            val provider = result.entryCdnProviders[ip]
            Text("中转点：$ip${provider?.let { "（$it）" }.orEmpty()}",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (result.exitIp.isNotBlank()) {
        Text("落地点 IP：${result.exitIp}", style = MaterialTheme.typography.bodySmall)
    }
    if (result.state == LinkTypeTestState.RELAY) {
        Text("CDN：未命中已知 CDN 地址段", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (result.message.isNotBlank()) {
        Text(result.message, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

private enum class HomeTestDetails {
    LINK_TYPE,
    UNLOCK
}

@Composable
private fun HomeUnlockTestDetails(
    items: List<UnlockTestResult>,
    isRunning: Boolean,
    completedCount: Int
) {
    Column(
        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isRunning) {
            LinearProgressIndicator(
                progress = (completedCount.toFloat() / items.size).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            )
        }
        items.forEachIndexed { index, result ->
            val color = when (result.state) {
                UnlockTestState.UNLOCKED -> MaterialTheme.colorScheme.primary
                UnlockTestState.BLOCKED, UnlockTestState.ERROR -> MaterialTheme.colorScheme.error
                UnlockTestState.PARTIAL, UnlockTestState.WARNING -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                HomeUnlockTestIcon(result.definition.id)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = result.definition.name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(result.statusText, style = MaterialTheme.typography.labelSmall, color = color)
                    }
                    Text(result.description, style = MaterialTheme.typography.bodySmall)
                    val metadata = listOfNotNull(
                        result.definition.category.title,
                        result.region.takeIf { it.isNotBlank() }?.let { "地区：$it" },
                        result.delayMs?.let { "延迟：${it} ms" }
                    ).joinToString(" · ")
                    Text(
                        text = metadata,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (index < items.lastIndex) {
                Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

// 测试选项列表与结果明细共用同一套品牌图标。
@Composable
private fun HomeUnlockTestIcon(id: String) {
    Image(
        painter = painterResource(unlockTestIconResource(id)),
        contentDescription = null,
        modifier = Modifier.size(32.dp),
        contentScale = ContentScale.Fit
    )
}

private fun Int.homeLatencyValue(): String = when {
    this >= 0 -> this.toString()
    this == -2 -> "超时"
    else -> "未测"
}

private fun Int.homeLatencyUnit(): String = if (this >= 0) " ms" else ""

@Composable
private fun Int.latencyColor(): Color = when {
    this == -2 -> MaterialTheme.colorScheme.error
    this < 0 -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onSurface
}

private fun Float.homeSpeedValue(): String =
    if (isFinite() && this > 0f) "%.1f".format(Locale.ROOT, this) else "未测"
