package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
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
    stacked: Boolean,
    showExit: Boolean,
    showEntry: Boolean,
    vpnState: VpnState,
    running: Boolean,
    autoSelecting: Boolean
) {
    val options by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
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
            autoTest = options.autoLinkTest,
            onAutoTest = { viewModel.setAutoTest(link = true, enabled = it) },
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(linkStages) },
            onStop = if (canStop && !stopInIpPanel) viewModel::stopCurrentTest else null
        ) {
            val loss = if (SpeedTestStage.PACKET_LOSS in linkStages) {
                viewModel.homePacketLoss.collectAsStateWithLifecycle().value
            } else null
            Column(Modifier.padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                linkStages.chunked(if (stacked) 1 else 2).forEach { pair ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { stage ->
                            val value = when (stage) {
                                SpeedTestStage.TCPING -> tcping.homeLatencyValue() + tcping.homeLatencyUnit()
                                SpeedTestStage.URL_TEST -> urlTest.homeLatencyValue() + urlTest.homeLatencyUnit()
                                SpeedTestStage.PACKET_LOSS -> PacketLoss.label(loss)
                                SpeedTestStage.BANDWIDTH -> {
                                    val speed = node?.downloadMbps ?: 0f
                                    if (speed > 0f) "${speed.homeSpeedValue()} Mbps" else "未测"
                                }
                                SpeedTestStage.IP_QUALITY -> error("IP 质量不属于链路指标")
                            }
                            LinkMetric(stage, activeLink == stage, value, loss)
                        }
                    }
                }
            }
        }
    }
    if (hasIpPanel) {
        val unlockAction: @Composable () -> Unit = {
            if (SpeedTestStage.IP_QUALITY in ipStages) {
                Row(Modifier.clickable { showUnlockDetails = true }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("解锁 " + if (isUnlockTesting) "检测中" else unlockSummary,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        QualityPanel(
            title = "IP 质量",
            autoTest = options.autoIpTest,
            onAutoTest = { viewModel.setAutoTest(link = false, enabled = it) },
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(ipStages, includeExit = showExit, includeEntry = showEntry) },
            onStop = if (canStop && stopInIpPanel) viewModel::stopCurrentTest else null
        ) {
            if (!showExit) Row(Modifier.padding(horizontal = 14.dp)) { unlockAction() }
            if (showExit || showEntry) {
                val entry by viewModel.entrySnapshot.collectAsStateWithLifecycle()
                val state by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
                val metadata by viewModel.ipMetadata.collectAsStateWithLifecycle()
                val settings by viewModel.ipAddressTestSettings.collectAsStateWithLifecycle()
                HomeAddressRows(
                    state.takeIf { showExit }, entry.takeIf { showEntry },
                    settings, metadata, vpnState == VpnState.CONNECTED,
                    exitAction = unlockAction
                )
            }
        }
    }
    if (showUnlockDetails) {
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { showUnlockDetails = false },
            confirmButton = {
                DialogAction(onClick = { showUnlockDetails = false }) { Text("关闭") }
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
    autoTest: Boolean,
    onAutoTest: (Boolean) -> Unit,
    enabled: Boolean,
    onStart: () -> Unit,
    onStop: (() -> Unit)?,
    content: @Composable () -> Unit
) {
    Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("自动测试", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 6.dp))
                Switch(
                    checked = autoTest,
                    onCheckedChange = onAutoTest,
                    modifier = Modifier.semantics { contentDescription = "$title，自动测试" }
                )
                if (onStop != null) {
                    TextButton(onClick = onStop) { Text("停止检测") }
                } else IconButton(onClick = onStart, enabled = enabled) {
                    Icon(Icons.Outlined.PlayCircle, contentDescription = "检测$title",
                        tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                }
            }
            content()
        }
    }
}

@Composable
private fun RowScope.LinkMetric(stage: SpeedTestStage, testing: Boolean, value: String, loss: Float?) {
    val colors = MaterialTheme.colorScheme
    val icon = when (stage) {
        SpeedTestStage.TCPING -> Icons.Outlined.ShowChart
        SpeedTestStage.URL_TEST -> Icons.Outlined.Timer
        SpeedTestStage.PACKET_LOSS -> Icons.Outlined.SignalCellularAlt
        else -> Icons.Outlined.Speed
    }
    val number = value.takeWhile { it.isDigit() || it == '.' }
    val accent = when {
        testing -> colors.primary
        value in listOf("无响应", "检测失败", "超时") -> colors.error
        number.isEmpty() -> colors.onSurfaceVariant
        stage == SpeedTestStage.PACKET_LOSS && loss != null -> when {
            loss == 0f -> Color(0xFF239865)
            loss <= 5f -> Color(0xFFC19600)
            loss <= 15f -> Color(0xFFE67819)
            else -> colors.error
        }
        else -> colors.primary
    }
    Surface(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(14.dp),
        color = if (testing) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.48f)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (stage == SpeedTestStage.URL_TEST) "204" else stage.shortTitle,
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Icon(icon, null, Modifier.size(18.dp), tint = accent)
            }
            Text(buildAnnotatedString {
                if (testing || number.isEmpty()) {
                    withStyle(SpanStyle(fontSize = 19.sp)) { append(if (testing) "测试中" else value) }
                } else {
                    append(number)
                    withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal)) { append(value.drop(number.length)) }
                }
            }, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = accent)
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

private fun Float.homeSpeedValue(): String =
    if (isFinite() && this > 0f) "%.1f".format(Locale.ROOT, this) else "未测"
