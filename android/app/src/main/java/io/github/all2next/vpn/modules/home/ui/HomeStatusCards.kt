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
    val progress by viewModel.speedTestProgress.collectAsStateWithLifecycle()
    var showUnlockDetails by remember { mutableStateOf(false) }
    val linkStages = displayStages.filter { it.category == SpeedTestCategory.LINK_QUALITY }
    val ipStages = displayStages.filter { it.category == SpeedTestCategory.IP_QUALITY }
    val canStart = !running && (vpnState == VpnState.CONNECTED || vpnState == VpnState.DISCONNECTED)
    val tcping = node?.tcpingLatency ?: -1
    val urlTest = node?.urlTestLatency ?: -1
    val progressStage = progress?.stage
    val isUnlockTesting = ipTestState.isRunning ||
        ipTestState.items.any { it.state == UnlockTestState.TESTING } ||
        (isTesting && progressStage == SpeedTestStage.IP_QUALITY.title)
    val unlockSummary = if (ipTestState.items.isEmpty()) {
        "未测"
    } else {
        ipTestState.items.count { it.state == UnlockTestState.UNLOCKED }.toString() +
            "/" + ipTestState.items.size
    }
    if (displayStages.isNotEmpty() || showExit) {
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
                    { viewModel.startCurrentNodeDataTest(ipStages, includeExit = showExit) }
                ) {
                    if (SpeedTestStage.IP_QUALITY in ipStages) {
                        QualityMetric("解锁", if (isUnlockTesting) "检测中" else unlockSummary, MaterialTheme.colorScheme.primary) {
                            showUnlockDetails = true
                        }
                    }
                    if (showExit) {
                        val state by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
                        val countries by viewModel.ipCountryCodes.collectAsStateWithLifecycle()
                        val snapshot = if (vpnState == VpnState.CONNECTED) state.after else state.before
                        val addresses = (snapshot.ipv4Results + snapshot.ipv6Results).filter { it.address != null }
                        val regions = addresses.mapNotNull { it.normalizedAddress?.let(countries::get) }.distinct()
                        val placeholder = when (snapshot.status) {
                            IpAddressDetectionStatus.CHECKING -> "检测中"
                            IpAddressDetectionStatus.COMPLETE -> null
                            IpAddressDetectionStatus.NOT_CHECKED -> "未测"
                            else -> "检测失败"
                        }
                        val region = if (regions.size > 1) "多个地区"
                            else CountryCodeResolver.displayName(regions.firstOrNull()) ?: "地区未知"
                        val cf = when {
                            addresses.isEmpty() -> "未知"
                            addresses.all { it.cloudflare == true } -> "命中"
                            addresses.any { it.cloudflare == true } -> "部分命中"
                            addresses.all { it.cloudflare == false } -> "未命中"
                            else -> "未知"
                        }
                        QualityMetric("地区", placeholder ?: region)
                        QualityMetric("CDN（CF）", placeholder ?: cf)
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

    if (showUnlockDetails) {
        AlertDialog(
            onDismissRequest = { showUnlockDetails = false },
            confirmButton = {
                TextButton(onClick = { showUnlockDetails = false }) { Text("关闭") }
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
