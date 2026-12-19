package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.outlined.Speed
import io.github.all2next.vpn.shared.ui.AppDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.node.api.NodeTestResult
import io.github.all2next.vpn.modules.node.api.PacketLoss
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import io.github.all2next.vpn.modules.node.api.ui.unlockTestIconResource
import io.github.all2next.vpn.modules.node.api.ui.nodeListProtocolLabel
import java.util.Locale

private val nodeListProtocolColor = Color(0xFFF97910)
private val nodeListResultColor = Color(0xFF009966)
private val nodeListResultErrorColor = Color(0xFFFF0099)

private data class NodeTestResultDisplay(
    val text: String? = null,
    val isError: Boolean = false,
    val passedUnlockIcons: List<PassedUnlockIcon> = emptyList()
)

private data class PassedUnlockIcon(
    val id: String,
    val name: String
)

private fun nodeTestResultDisplay(
    node: Node,
    stored: NodeTestResult?,
    stage: ManualGroupTestStage,
    isTestRunning: Boolean
): NodeTestResultDisplay? {
    if (isTestRunning) {
        return NodeTestResultDisplay("测试中", isError = false)
    }

    val latestStage = stored?.lastTestStage
        ?.let { saved -> ManualGroupTestStage.entries.find { it.name == saved } ?: return null }
        ?: stage

    return when (latestStage) {
        ManualGroupTestStage.TCPING, ManualGroupTestStage.PACKET_LOSS -> {
            val ms = stored?.tcpingLatency ?: node.tcpingLatency
            if (ms == -1 && stored?.packetLossPercent == null) return null
            val tcp = when {
                !node.supportsTcping() -> "不适用"
                ms > 0 -> "$ms ms"
                ms == -1 -> "未测"
                else -> "超时"
            }
            NodeTestResultDisplay("TCP $tcp\n入口丢包 ${PacketLoss.label(stored?.packetLossPercent)}")
        }
        ManualGroupTestStage.URL_TEST -> {
            val ms = stored?.urlTestLatency ?: node.urlTestLatency
            if (ms == -1 && stored?.linkLossPercent == null) return null
            val delay = if (ms > 0) "$ms ms" else "失败"
            NodeTestResultDisplay("204 $delay\n链路丢包 ${PacketLoss.label(stored?.linkLossPercent)} · 抖动 ${stored?.jitterMs ?: "—"} ms",
                isError = ms < -1)
        }

        ManualGroupTestStage.BANDWIDTH -> {
            val storedSpeed = stored?.downloadMbps
            val speed = storedSpeed?.takeIf { it > 0f }
                ?: node.downloadMbps.takeIf { it > 0f }
                // 只有最近一次测试是带宽测速时，已保存的 0 才表示测速失败。
                ?: storedSpeed?.takeIf {
                    it <= 0f && stored.lastTestStage == ManualGroupTestStage.BANDWIDTH.name
                }
            speed?.let {
                if (it <= 0f) {
                    NodeTestResultDisplay("失败", isError = true)
                } else {
                    val value = if (it >= 100f) {
                        it.toInt().toString()
                    } else {
                        String.format(Locale.US, "%.1f", it)
                    }
                    NodeTestResultDisplay(if (stored?.bandwidthLowerBound == true) "≥$value Mbps" else "$value Mbps")
                }
            }
        }

        ManualGroupTestStage.IP_QUALITY -> {
            val results = stored?.unlockTests?.items.orEmpty()
            val passedIcons = results
                .filter { it.state == UnlockTestState.UNLOCKED }
                .map { PassedUnlockIcon(it.definition.id, it.definition.name) }
            passedIcons.takeIf { it.isNotEmpty() }
                ?.let { NodeTestResultDisplay(passedUnlockIcons = it) }
        }
    }
}

@Composable
internal fun NodeListItem(
    modifier: Modifier = Modifier,
    node: Node,
    isSelected: Boolean,
    enabled: Boolean,
    displaySettings: NodeDisplaySettings,
    coreSettings: ProtocolCoreSettings,
    testResult: NodeTestResult?,
    testStage: ManualGroupTestStage,
    isTestRunning: Boolean,
    canStartTest: Boolean,
    onTest: ((ManualGroupTestStage) -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    var testMenuExpanded by remember(node.id) { mutableStateOf(false) }
    val protocolLabel = remember(node.type, node.rawLink, displaySettings, coreSettings) {
        node.nodeListProtocolLabel(displaySettings, coreSettings)
    }
    val displayedTestResult = remember(
        node,
        testResult,
        testStage,
        isTestRunning
    ) {
        nodeTestResultDisplay(
            node = node,
            stored = testResult,
            stage = testStage,
            isTestRunning = isTestRunning
        )
    }
    val previousMetrics = remember(testResult, isTestRunning) {
        if (isTestRunning || testResult == null) emptyList() else buildList {
            val last = testResult.lastTestStage
            if (last != ManualGroupTestStage.TCPING.name && last != ManualGroupTestStage.PACKET_LOSS.name &&
                testResult.packetLossPercent != null) {
                val tcp = testResult.tcpingLatency.takeIf { it > 0 }?.let { "TCP $it ms · " }.orEmpty()
                add("${tcp}入口丢包 ${PacketLoss.label(testResult.packetLossPercent)}")
            }
            if (last != ManualGroupTestStage.URL_TEST.name && testResult.linkLossPercent != null) {
                val delay = testResult.urlTestLatency.takeIf { it > 0 }?.let { "$it ms" } ?: "失败"
                add("204 $delay · 链路丢包 ${PacketLoss.label(testResult.linkLossPercent)} · 抖动 ${testResult.jitterMs ?: "—"} ms")
            }
        }
    }
    val regionMarker = node.getRegionMarker().takeUnless { it == "🌐" }
    val serverAddress = if (node.server.contains(':') && !node.server.startsWith('[')) {
        "[${node.server}]"
    } else {
        node.server
    }
    val serverEndpointLabel = when {
        displaySettings.showAddress && displaySettings.showPort ->
            "$serverAddress : ${node.port}"
        displaySettings.showAddress -> serverAddress
        displaySettings.showPort -> node.port.toString()
        else -> null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (isSelected) groupAccent.copy(alpha = 0.09f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clickable(enabled = enabled) { onClick() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(10.dp)
                    .fillMaxHeight()
            ) {
                if (isSelected) {
                    Row {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .fillMaxHeight()
                                .padding(vertical = 10.dp)
                                .background(groupAccent, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (regionMarker != null) {
                        val isRegionCode = regionMarker.length == 2 &&
                            regionMarker.all { it in 'A'..'Z' }
                        Text(
                            text = regionMarker,
                            fontSize = if (isRegionCode) 14.sp else 20.sp,
                            lineHeight = 24.sp,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    Text(
                        text = node.getDisplayName(),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (node.isAvailable) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (onTest != null || onShare != null || onEdit != null || onDelete != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            onTest?.let { test ->
                                Box {
                                    IconButton(
                                        onClick = { testMenuExpanded = true },
                                        enabled = canStartTest,
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Speed,
                                            contentDescription = "测试节点",
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    AppDropdownMenu(
                                        expanded = testMenuExpanded,
                                        onDismissRequest = { testMenuExpanded = false }
                                    ) {
                                        ManualGroupTestStage.entries.filterNot { it == ManualGroupTestStage.PACKET_LOSS }.forEach { stage ->
                                            DropdownMenuItem(
                                                text = { Text(stage.displayName()) },
                                                onClick = {
                                                    testMenuExpanded = false
                                                    test(stage)
                                                },
                                                enabled = canStartTest
                                            )
                                        }
                                    }
                                }
                            }
                            onShare?.let { share ->
                                IconButton(
                                    onClick = share,
                                    enabled = enabled,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = "分享节点",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            onEdit?.let { edit ->
                                IconButton(
                                    onClick = edit,
                                    enabled = enabled,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "编辑节点",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            onDelete?.let { delete ->
                                IconButton(
                                    onClick = delete,
                                    enabled = enabled,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteForever,
                                        contentDescription = "删除节点",
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                serverEndpointLabel?.let { endpointLabel ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = endpointLabel,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (protocolLabel.isNotBlank()) {
                        Text(
                            text = protocolLabel,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodySmall,
                            color = nodeListProtocolColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    } else if (displayedTestResult != null) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    displayedTestResult?.let { result ->
                        if (result.passedUnlockIcons.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .widthIn(max = 132.dp)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                result.passedUnlockIcons.forEach { icon ->
                                    Image(
                                        painter = painterResource(unlockTestIconResource(icon.id)),
                                        contentDescription = icon.name,
                                        modifier = Modifier.size(18.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                            }
                        } else {
                            result.text?.let { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (result.isError) {
                                        nodeListResultErrorColor
                                    } else {
                                        nodeListResultColor
                                    },
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                previousMetrics.forEach { summary ->
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = nodeListResultColor)
                }
            }
        }
    }
}

private fun ManualGroupTestStage.displayName(): String = when (this) {
    ManualGroupTestStage.TCPING -> "入口测试"
    ManualGroupTestStage.URL_TEST -> "204 链路测试"
    ManualGroupTestStage.PACKET_LOSS -> "入口测试"
    ManualGroupTestStage.BANDWIDTH -> "带宽测速"
    ManualGroupTestStage.IP_QUALITY -> "解锁测试"
}
