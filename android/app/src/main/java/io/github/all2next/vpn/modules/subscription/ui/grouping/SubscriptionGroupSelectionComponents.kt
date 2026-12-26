package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.util.TrafficUsageFormatter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class SubscriptionTrafficStatus {
    UNKNOWN,
    SAFE,
    WARNING,
    CRITICAL,
    EXHAUSTED
}

private data class SubscriptionTrafficInfo(
    val text: String,
    val status: SubscriptionTrafficStatus,
    val progress: Float?
)

@Composable
internal fun PersonalSourceUserAgentOption(
    title: String,
    mode: PersonalSourceUserAgentMode,
    selectedMode: PersonalSourceUserAgentMode,
    enabled: Boolean,
    onSelect: (PersonalSourceUserAgentMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onSelect(mode) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selectedMode == mode,
            onClick = { onSelect(mode) },
            enabled = enabled
        )
        Text(
            text = title,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            },
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
internal fun SubscriptionGroupCard(
    modifier: Modifier = Modifier,
    group: SubscriptionGroup,
    nodeCount: Int,
    isRefreshing: Boolean,
    selected: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    GroupCard(
        modifier = modifier,
        name = group.name,
        nodeCount = nodeCount,
        isRefreshing = isRefreshing,
        updatedAt = group.updatedAt,
        status = "长期有效",
        selected = selected,
        onLongClick = onLongClick,
        onClick = onClick
    )
}

@Composable
internal fun UserSubscriptionGroupCard(
    modifier: Modifier = Modifier,
    group: NodeGroupSummary,
    nodeCount: Int,
    isRefreshing: Boolean,
    selected: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    GroupCard(
        modifier = modifier,
        name = group.name,
        personal = true,
        subscriptionUrl = group.subscriptionUrl,
        nodeCount = nodeCount,
        isRefreshing = isRefreshing,
        traffic = personalSubscriptionTrafficV2(group),
        updatedAt = group.subscriptionUpdatedAt,
        status = if (group.subscriptionUrl.isNullOrBlank()) null else personalSubscriptionStatus(group),
        selected = selected,
        onLongClick = onLongClick,
        onClick = onClick
    )
}

@Composable
internal fun SubscriptionGroupActionsDialog(
    sourceName: String,
    onDismissRequest: () -> Unit,
    onViewDetails: () -> Unit,
    onRefresh: (() -> Unit)?,
    onImport: (() -> Unit)? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onDelete: () -> Unit,
    deleteLabel: String = "删除",
    onEdit: (() -> Unit)? = null
) {
    fun selectAction(action: () -> Unit) {
        onDismissRequest()
        action()
    }

    AppAlertDialog(
        contentScrolls = true,
        onDismissRequest = onDismissRequest,
        title = { Text(sourceName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SubscriptionGroupActionRow("详情", Icons.Rounded.ChevronRight) {
                    selectAction(onViewDetails)
                }
                if (onRefresh != null) SubscriptionGroupActionRow("刷新", Icons.Rounded.Refresh) {
                    selectAction(onRefresh)
                }
                if (onImport != null) SubscriptionGroupActionRow("导入节点", Icons.Rounded.Folder) {
                    selectAction(onImport)
                }
                if (onMoveUp != null) SubscriptionGroupActionRow("上移", Icons.Rounded.KeyboardArrowUp) {
                    selectAction(onMoveUp)
                }
                if (onMoveDown != null) SubscriptionGroupActionRow("下移", Icons.Rounded.KeyboardArrowDown) {
                    selectAction(onMoveDown)
                }
                if (onEdit != null) {
                    SubscriptionGroupActionRow("编辑", Icons.Rounded.Edit) {
                        selectAction(onEdit)
                    }
                }
                SubscriptionGroupActionRow(
                    label = deleteLabel,
                    icon = Icons.Rounded.Delete,
                    color = MaterialTheme.colorScheme.error
                ) {
                    selectAction(onDelete)
                }
            }
        },
        confirmButton = {
            DialogAction(onClick = onDismissRequest) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun SubscriptionGroupActionRow(
    label: String,
    icon: ImageVector,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color)
        Text(text = label, color = color, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun SubscriptionImportOption(
    modifier: Modifier,
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun GroupCard(
    personal: Boolean = false,
    modifier: Modifier = Modifier,
    name: String,
    subscriptionUrl: String? = null,
    nodeCount: Int,
    isRefreshing: Boolean = false,
    traffic: SubscriptionTrafficInfo? = null,
    updatedAt: Long? = null,
    status: String? = null,
    selected: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    val progressColor = when (traffic?.status) {
        SubscriptionTrafficStatus.SAFE -> Color(0xFF2E7D32)
        SubscriptionTrafficStatus.WARNING -> Color(0xFFF9A825)
        SubscriptionTrafficStatus.CRITICAL -> MaterialTheme.colorScheme.error
        SubscriptionTrafficStatus.EXHAUSTED -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier.fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = "打开仓库源操作",
                onLongClick = onLongClick,
                onClick = onClick
            )
            .pointerInput(Unit) {
                // 横向拖动取消点按和长按，避免滑动误触。
                detectHorizontalDragGestures { _, _ -> }
            }
            .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (selected) Icon(Icons.Rounded.Check, "已选中", Modifier.size(22.dp), tint = groupAccent)
            }
            val kind = if (!personal) null else if (subscriptionUrl.isNullOrBlank()) "普通分组" else "订阅分组"
            val updated = when {
                isRefreshing -> "刷新中"
                personal && subscriptionUrl.isNullOrBlank() -> null
                else -> formatRelativeUpdate(updatedAt)?.let { "${it}更新" }
            }
            Text(listOfNotNull(kind, "$nodeCount 个节点", updated, status?.takeIf { it == "长期有效" }).joinToString(" · "),
                color = muted, style = MaterialTheme.typography.bodySmall)
            if (status != null && status != "长期有效") {
                val expired = status.startsWith("已过期")
                Text(if (expired || status == "有效期未知") status else "$status 到期",
                    color = if (expired) colors.error else muted, style = MaterialTheme.typography.bodySmall)
            }
            if (traffic != null) {
                traffic.progress?.let { progress ->
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = progressColor,
                        trackColor = colors.onSurface.copy(alpha = 0.1f)
                    )
                }
                Text(traffic.text, color = muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        IconButton(onClick = onLongClick) {
            Icon(Icons.Rounded.MoreHoriz, "管理$name", Modifier.size(24.dp), tint = groupAccent)
        }
    }
}

private val subscriptionExpireFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun formatRelativeUpdate(updatedAt: Long?): String? {
    val timestamp = updatedAt?.takeIf { it > 0L } ?: return null
    val elapsed = (System.currentTimeMillis() - timestamp).coerceAtLeast(0L)
    return when {
        elapsed < 60_000L -> "刚刚"
        elapsed < 3_600_000L -> "${elapsed / 60_000L}分钟前"
        elapsed < 86_400_000L -> "${elapsed / 3_600_000L}小时前"
        elapsed < 604_800_000L -> "${elapsed / 86_400_000L}天前"
        else -> runCatching {
            Instant.ofEpochMilli(timestamp)
                .atZone(ZoneId.systemDefault())
                .format(subscriptionExpireFormatter)
        }.getOrNull() ?: "更新时间未知"
    }
}

private fun personalSubscriptionTrafficV2(group: NodeGroupSummary): SubscriptionTrafficInfo? {
    val hasTraffic = group.subscriptionUploadBytes != null ||
        group.subscriptionDownloadBytes != null ||
        group.subscriptionTotalBytes != null
    if (!hasTraffic) return null

    val upload = group.subscriptionUploadBytes?.coerceAtLeast(0L) ?: 0L
    val download = group.subscriptionDownloadBytes?.coerceAtLeast(0L) ?: 0L
    val used = if (upload > Long.MAX_VALUE - download) Long.MAX_VALUE else upload + download
    val total = group.subscriptionTotalBytes?.coerceAtLeast(0L)
        ?: return SubscriptionTrafficInfo(
            text = "已用 ${TrafficUsageFormatter.formatBytes(used)}",
            status = SubscriptionTrafficStatus.UNKNOWN,
            progress = null
        )

    if (total <= 0L) {
        return SubscriptionTrafficInfo(
            text = "总量 ${TrafficUsageFormatter.formatBytes(total)} / 已用 ${TrafficUsageFormatter.formatBytes(used)}",
            status = SubscriptionTrafficStatus.UNKNOWN,
            progress = 0f
        )
    }

    val usedRatio = used.toDouble() / total.toDouble()
    val remainingRatio = 1.0 - usedRatio
    val status = when {
        remainingRatio < 0.0 -> SubscriptionTrafficStatus.EXHAUSTED
        remainingRatio >= 0.5 -> SubscriptionTrafficStatus.SAFE
        remainingRatio >= 0.1 -> SubscriptionTrafficStatus.WARNING
        else -> SubscriptionTrafficStatus.CRITICAL
    }

    return SubscriptionTrafficInfo(
        text = "总量 ${TrafficUsageFormatter.formatBytes(total)} / 已用 ${TrafficUsageFormatter.formatBytes(used)}",
        status = status,
        progress = remainingRatio.coerceIn(0.0, 1.0).toFloat()
    )
}

private fun personalSubscriptionStatus(group: NodeGroupSummary): String {
    val expireAt = group.subscriptionExpireAt?.takeIf { it > 0L }
        ?: return "长期有效"
    val formatted = runCatching {
        Instant.ofEpochMilli(expireAt)
            .atZone(ZoneId.systemDefault())
            .format(subscriptionExpireFormatter)
    }.getOrNull() ?: return "有效期未知"
    return if (expireAt <= System.currentTimeMillis()) {
        "已过期 $formatted"
    } else {
        formatted
    }
}
