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
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.UnlockTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import io.github.all2next.vpn.modules.node.api.LinkTypeTestResult
import io.github.all2next.vpn.modules.node.api.LinkTypeTestState
import io.github.all2next.vpn.modules.node.api.LinkIpAddress
import io.github.all2next.vpn.modules.node.api.SpeedTestProgress
import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import kotlinx.coroutines.flow.StateFlow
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

/** 扁平展示首页已配置的五项测速结果。 */
@Composable
internal fun HomeTestsCard(
    node: Node?,
    displayStages: List<SpeedTestStage>,
    isTesting: Boolean,
    isHysteriaBandwidthAdapting: Boolean,
    hasActiveTest: Boolean,
    progressFlow: StateFlow<SpeedTestProgress?>,
    ipTestState: UnlockTestUiState,
    linkTypeResult: LinkTypeTestResult,
    onStartTests: () -> Unit,
    onInterruptTests: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress by progressFlow.collectAsStateWithLifecycle()
    var detailsDialog by remember { mutableStateOf<HomeTestDetails?>(null) }
    val displayedStages = SpeedTestStage.entries.filter { it in displayStages }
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
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val primaryStages = displayedStages.filter {
            it == SpeedTestStage.TCPING || it == SpeedTestStage.URL_TEST || it == SpeedTestStage.BANDWIDTH
        }
        if (primaryStages.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                primaryStages.forEachIndexed { index, stage ->
                    if (index > 0) {
                        Box(Modifier.width(1.dp).height(42.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)))
                    }
                    when (stage) {
                        SpeedTestStage.TCPING -> HomeFlatTestMetric(
                            label = "TCPing", value = tcping.homeLatencyValue(), unit = tcping.homeLatencyUnit(), color = tcping.latencyColor(),
                            isTesting = isTesting && progressStage == "TCPing", modifier = Modifier.weight(1f)
                        )
                        SpeedTestStage.URL_TEST -> HomeFlatTestMetric(
                            label = "204Test", value = urlTest.homeLatencyValue(), unit = urlTest.homeLatencyUnit(), color = urlTest.latencyColor(),
                            isTesting = isTesting && progressStage == "URL Test", modifier = Modifier.weight(1f)
                        )
                        SpeedTestStage.BANDWIDTH -> HomeFlatTestMetric(
                            label = "带宽测速", value = (node?.downloadMbps ?: 0f).homeSpeedValue(), unit = "Mbps",
                            color = MaterialTheme.colorScheme.onSurface,
                            isTesting = isHysteriaBandwidthAdapting || (isTesting && progressStage == "带宽测速"),
                            modifier = Modifier.weight(1f)
                        )
                        else -> Unit
                    }
                }
            }
        }
        if (SpeedTestStage.LINK_TYPE in displayedStages) {
            HomeTestDetailsRow("链路类型检测", linkTypeSummary, linkTypeColor) {
                detailsDialog = HomeTestDetails.LINK_TYPE
            }
        }
        if (SpeedTestStage.IP_QUALITY in displayedStages) {
            HomeTestDetailsRow("流媒体与 AI 解锁检测", unlockSummary, MaterialTheme.colorScheme.primary) {
                detailsDialog = HomeTestDetails.UNLOCK
            }
        }
        if (displayedStages.isEmpty()) {
            Text("当前未启用检测项", style = MaterialTheme.typography.bodyMedium)
        }
        if (hasActiveTest) {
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
        if (hasActiveTest || displayedStages.isNotEmpty()) {
            TextButton(
                onClick = if (hasActiveTest) onInterruptTests else onStartTests,
                modifier = Modifier.align(Alignment.End),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = if (hasActiveTest) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(
                    imageVector = if (hasActiveTest) Icons.Outlined.StopCircle else Icons.Filled.PlayArrow,
                    contentDescription = null, modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (hasActiveTest) "停止检测" else "开始检测")
            }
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
private fun HomeTestDetailsRow(label: String, summary: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = color)
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = color)
    }
}

@Composable
private fun HomeFlatTestMetric(
    label: String,
    value: String,
    unit: String,
    color: Color,
    isTesting: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (isTesting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            unit,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
private fun HomeTestTableDivider() {
    Box(
        Modifier.width(1.dp).height(38.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    )
}

@Composable
private fun HomeTestTableCell(
    label: String,
    value: String,
    modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    isTesting: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Column(
        modifier = modifier.fillMaxHeight().then(clickableModifier).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (onClick != null) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "查看详情",
                    modifier = Modifier.padding(start = 2.dp).size(11.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (isTesting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(3.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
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
    else -> "未测速"
}

private fun Int.homeLatencyUnit(): String = if (this >= 0) "ms" else ""

@Composable
private fun Int.latencyColor(): Color = when {
    this == -2 -> MaterialTheme.colorScheme.error
    this < 0 -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> MaterialTheme.colorScheme.onSurface
}

private fun Float.homeSpeedValue(): String =
    if (isFinite() && this > 0f) "%.1f".format(Locale.ROOT, this) else "未测"
