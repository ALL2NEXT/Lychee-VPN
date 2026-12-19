package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import androidx.compose.foundation.Image
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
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
    val options by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
    val node by viewModel.homeTestNode.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val ipTestState by viewModel.unlockTestState.collectAsStateWithLifecycle()
    val progress by viewModel.speedTestProgress.collectAsStateWithLifecycle()
    var showUnlockDetails by remember { mutableStateOf(false) }
    val canStart = !running && (vpnState == VpnState.CONNECTED || vpnState == VpnState.DISCONNECTED)
    val tcping = node?.tcpingLatency ?: -1
    val urlTest = node?.urlTestLatency ?: -1
    val progressStage = progress?.stage
    val activeLink = if (running) {
        when (progressStage) {
            "入口测试" -> SpeedTestStage.TCPING
            "204 链路测试" -> SpeedTestStage.URL_TEST
            SpeedTestStage.PACKET_LOSS.shortTitle -> SpeedTestStage.PACKET_LOSS
            SpeedTestStage.BANDWIDTH.title -> SpeedTestStage.BANDWIDTH
            else -> null
        }
    } else null
    val isUnlockTesting = ipTestState.isRunning ||
        ipTestState.items.any { it.state == UnlockTestState.TESTING } ||
        (isTesting && progressStage == SpeedTestStage.IP_QUALITY.title)
    val canStop = running && !autoSelecting
    val unlockSummary = if (ipTestState.items.isEmpty()) {
        "未测"
    } else {
        ipTestState.items.count { it.state == UnlockTestState.UNLOCKED }.toString() +
            "/" + ipTestState.items.size
    }
    if (autoSelecting) progress?.let { current ->
        val count = if (current.total > 0) " ${current.completed}/${current.total}" else ""
        Text("${current.title} · ${current.stage}$count", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp))
    }
    if (displayStages.isNotEmpty()) {
        QualityPanel(
            title = "测试项",
            autoTest = options.autoLinkTest,
            onAutoTest = { viewModel.setAutoTest(link = true, enabled = it) },
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(displayStages) },
            onStop = if (canStop) viewModel::stopCurrentTest else null
        ) {
            val metrics by viewModel.homeMetrics.collectAsStateWithLifecycle()
            val loss = metrics?.packetLossPercent
            val visible = displayStages.map {
                if (it == SpeedTestStage.PACKET_LOSS) SpeedTestStage.TCPING else it
            }.distinct()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                visible.forEach { stage ->
                    val value = when (stage) {
                        SpeedTestStage.TCPING -> if (node?.supportsTcping() == false) "TCP 不适用"
                            else "TCP " + tcping.homeLatencyValue() + tcping.homeLatencyUnit()
                        SpeedTestStage.URL_TEST -> urlTest.homeLatencyValue() + urlTest.homeLatencyUnit()
                        SpeedTestStage.PACKET_LOSS -> PacketLoss.label(loss)
                        SpeedTestStage.BANDWIDTH -> {
                            val speed = node?.downloadMbps ?: 0f
                            val prefix = if (metrics?.bandwidthLowerBound == true) "≥" else ""
                            if (speed > 0f) "$prefix${speed.homeSpeedValue()} Mbps" else "未测"
                        }
                        SpeedTestStage.IP_QUALITY -> unlockSummary
                    }
                    val unlock = stage == SpeedTestStage.IP_QUALITY
                    val detail = when (stage) {
                        SpeedTestStage.TCPING -> "入口丢包 ${PacketLoss.label(loss)}"
                        SpeedTestStage.URL_TEST -> "链路丢包 ${PacketLoss.label(metrics?.linkLossPercent)}\n抖动 ${metrics?.jitterMs ?: "—"} ms"
                        else -> null
                    }
                    TestMetric(stage, if (unlock) isUnlockTesting else activeLink == stage, value, loss, detail,
                        if (unlock) Modifier.clickable(role = Role.Button, onClickLabel = "查看解锁测试详情") {
                            showUnlockDetails = true
                        } else Modifier)
                }
            }
        }
    }
    if (showExit || showEntry) {
        QualityPanel(
            title = "IP 信息",
            autoTest = options.autoIpTest,
            onAutoTest = { viewModel.setAutoTest(link = false, enabled = it) },
            enabled = canStart,
            onStart = { viewModel.startCurrentNodeDataTest(emptyList(), includeExit = showExit, includeEntry = showEntry) },
            onStop = null
        ) {
            val entry by viewModel.entrySnapshot.collectAsStateWithLifecycle()
            val state by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
            val metadata by viewModel.originalAndEntryMetadata.collectAsStateWithLifecycle()
            val exitMetadata by viewModel.exitMetadata.collectAsStateWithLifecycle()
            HomeAddressRows(
                state.takeIf { showExit }, entry.takeIf { showEntry },
                IpAddressTestSettings.DEFAULT, metadata, exitMetadata, vpnState == VpnState.CONNECTED
            )
        }
    }
    if (showUnlockDetails) {
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { showUnlockDetails = false },
            confirmButton = {
                DialogAction(onClick = { showUnlockDetails = false }) { Text("关闭") }
            },
            title = { Text("解锁测试详情") },
            text = {
                if (ipTestState.items.isEmpty()) {
                    Text(if (isUnlockTesting) "正在进行解锁测试…" else "当前线路暂无解锁测试结果。")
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
                Row(
                    modifier = Modifier.heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(50))
                        .toggleable(autoTest, role = Role.Switch, onValueChange = onAutoTest)
                        .semantics { contentDescription = "$title，自动测试" },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("自动测试", style = MaterialTheme.typography.labelSmall)
                    Box(Modifier.width(42.dp), contentAlignment = Alignment.Center) {
                        Switch(
                            checked = autoTest,
                            onCheckedChange = null,
                            modifier = Modifier.wrapContentSize(unbounded = true).scale(0.68f)
                        )
                    }
                }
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
private fun RowScope.TestMetric(stage: SpeedTestStage, testing: Boolean, value: String, loss: Float?, detail: String?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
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
        Column(
            modifier.padding(horizontal = 3.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            BasicText(
                text = when (stage) {
                    SpeedTestStage.URL_TEST -> "204"
                    SpeedTestStage.IP_QUALITY -> stage.title
                    else -> stage.shortTitle
                },
                style = MaterialTheme.typography.labelMedium.copy(color = colors.onSurfaceVariant),
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                maxLines = 1
            )
            BasicText(
                text = if (testing) "测试中" else value,
                style = MaterialTheme.typography.titleMedium.copy(color = accent, fontWeight = FontWeight.Bold),
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 16.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!testing && detail != null) detail.lines().forEach {
                BasicText(it, style = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant),
                    autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 11.sp), maxLines = 1)
            }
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
                        result.region.takeIf { it.isNotBlank() }?.let { "地区：$it" },
                        result.delayMs?.let { "延迟：${it} ms" }
                    ).joinToString(" · ")
                    if (metadata.isNotEmpty()) Text(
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
