package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.SpeedTestCategory
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.PacketLoss
import io.github.all2next.vpn.modules.node.api.UnlockTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import java.util.Locale

@Composable
internal fun HomeTestsCard(
    viewModel: HomeViewModel,
    displayStages: List<SpeedTestStage>,
    showExit: Boolean,
    showEntry: Boolean,
    vpnState: VpnState,
    running: Boolean,
    autoSelecting: Boolean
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
    val activeLink = if (running) {
        when (progressStage) {
            "TCPing" -> SpeedTestStage.TCPING
            "URL Test" -> SpeedTestStage.URL_TEST
            SpeedTestStage.PACKET_LOSS.shortTitle -> SpeedTestStage.PACKET_LOSS
            SpeedTestStage.BANDWIDTH.title -> SpeedTestStage.BANDWIDTH
            else -> null
        }
    } else null
    val isUnlockTesting = ipTestState.isRunning ||
        ipTestState.items.any { it.state == UnlockTestState.TESTING } ||
        (isTesting && progressStage == SpeedTestStage.IP_QUALITY.title)
    val canStop = running && !autoSelecting
    val hasIpPanel = ipStages.isNotEmpty() || showExit || showEntry
    val stopInIpPanel = hasIpPanel && (linkStages.isEmpty() || isUnlockTesting ||
        (activeLink == null && progressStage != "准备测试"))
    val unlockSummary = if (ipTestState.items.isEmpty()) {
        "未测"
    } else {
        ipTestState.items.count { it.state == UnlockTestState.UNLOCKED }.toString() +
            "/" + ipTestState.items.size
    }
    if (linkStages.isNotEmpty()) {
        QualityPanel(
            title = "链路质量",
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(linkStages) },
            onStop = if (canStop && !stopInIpPanel) viewModel::stopCurrentTest else null
        ) {
            Row(Modifier.fillMaxWidth()) {
                if (SpeedTestStage.TCPING in linkStages) {
                    LinkMetric("TCPing", activeLink == SpeedTestStage.TCPING, tcping.homeLatencyValue() + tcping.homeLatencyUnit(), tcping.latencyColor())
                }
                if (SpeedTestStage.URL_TEST in linkStages) {
                    LinkMetric("204", activeLink == SpeedTestStage.URL_TEST, urlTest.homeLatencyValue() + urlTest.homeLatencyUnit(), urlTest.latencyColor())
                }
                if (SpeedTestStage.PACKET_LOSS in linkStages) {
                    val percent by viewModel.homePacketLoss.collectAsStateWithLifecycle()
                    val loss = percent
                    val color = when {
                        loss == null || loss < 0f -> MaterialTheme.colorScheme.onSurfaceVariant
                        loss == 0f -> Color(0xFF229960)
                        loss <= 5f -> Color(0xFFC19600)
                        loss <= 15f -> Color(0xFFE67819)
                        else -> MaterialTheme.colorScheme.error
                    }
                    LinkMetric("丢包率", activeLink == SpeedTestStage.PACKET_LOSS, PacketLoss.label(loss), color)
                }
                if (SpeedTestStage.BANDWIDTH in linkStages) {
                    val speed = node?.downloadMbps ?: 0f
                    LinkMetric("带宽", activeLink == SpeedTestStage.BANDWIDTH, if (speed > 0f) "${speed.homeSpeedValue()} Mbps" else "未测")
                }
            }
        }
    }
    if (hasIpPanel) {
        val unlockAction: @Composable () -> Unit = {
            if (SpeedTestStage.IP_QUALITY in ipStages) {
                TextButton(onClick = { showUnlockDetails = true }) {
                    Text("解锁 " + if (isUnlockTesting) "检测中" else unlockSummary)
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
        }
        QualityPanel(
            title = "IP 质量",
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(ipStages, includeExit = showExit, includeEntry = showEntry) },
            onStop = if (canStop && stopInIpPanel) viewModel::stopCurrentTest else null,
            headerAction = { if (!showExit) unlockAction() }
        ) {
            if (showExit || showEntry) {
                val entry by viewModel.entrySnapshot.collectAsStateWithLifecycle()
                val state by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
                val countries by viewModel.ipCountryCodes.collectAsStateWithLifecycle()
                val settings by viewModel.ipAddressTestSettings.collectAsStateWithLifecycle()
                HomeAddressRows(
                    state.takeIf { showExit }, entry.takeIf { showEntry },
                    settings, countries, vpnState == VpnState.CONNECTED,
                    exitAction = unlockAction
                )
            }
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
    enabled: Boolean,
    onStart: () -> Unit,
    onStop: (() -> Unit)?,
    headerAction: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                headerAction()
                if (onStop != null) {
                    TextButton(onClick = onStop) { Text("停止检测") }
                } else IconButton(onClick = onStart, enabled = enabled) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = "检测$title",
                        tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                }
            }
            content()
        }
    }
}

@Composable
private fun RowScope.LinkMetric(label: String, testing: Boolean, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(Modifier.weight(1f).padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (testing) "测试中" else value,
            style = MaterialTheme.typography.titleSmall,
            color = if (testing) MaterialTheme.colorScheme.primary else color
        )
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
