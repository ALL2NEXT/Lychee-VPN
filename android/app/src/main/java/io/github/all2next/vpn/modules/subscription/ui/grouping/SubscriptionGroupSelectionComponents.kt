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
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import kotlinx.coroutines.delay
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
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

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
    isRefreshing: Boolean,
    selected: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    GroupCard(
        modifier = modifier,
        name = group.name,
        isRefreshing = isRefreshing,
        updatedAt = group.updatedAt,
        subtitle = "远程",
        selected = selected,
        onLongClick = onLongClick,
        onClick = onClick
    )
}

@Composable
internal fun UserSubscriptionGroupCard(
    modifier: Modifier = Modifier,
    group: NodeGroupSummary,
    isRefreshing: Boolean,
    selected: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit
) {
    GroupCard(
        modifier = modifier,
        name = group.name,
        subtitle = sourceSubtitle(group),
        isRefreshing = isRefreshing,
        updatedAt = group.subscriptionUpdatedAt,
        expireAt = group.subscriptionExpireAt?.takeIf { it > 0 && !group.subscriptionUrl.isNullOrBlank() },
        selected = selected,
        onLongClick = onLongClick,
        onClick = onClick
    )
}

internal data class GroupDialogAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

@Composable
internal fun GroupActionsDialog(
    title: String,
    actions: List<GroupDialogAction>,
    onDismissRequest: () -> Unit
) {
    AppAlertDialog(
        contentScrolls = true,
        onDismissRequest = onDismissRequest,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                actions.forEach { action ->
                    SubscriptionGroupActionRow(
                        label = action.label,
                        icon = action.icon,
                        color = if (action.destructive) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        enabled = action.enabled,
                        onClick = {
                            onDismissRequest()
                            action.onClick()
                        }
                    )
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
internal fun SubscriptionGroupActionsDialog(
    sourceName: String,
    onDismissRequest: () -> Unit,
    onViewDetails: () -> Unit,
    onRefresh: (() -> Unit)?,
    onImport: (() -> Unit)? = null,
    onDelete: () -> Unit,
    deleteLabel: String = "删除",
    onEdit: (() -> Unit)? = null
) {
    val actions = buildList {
        add(GroupDialogAction("详情", Icons.Rounded.ChevronRight, onClick = onViewDetails))
        if (onRefresh != null) {
            add(GroupDialogAction("刷新", Icons.Rounded.Refresh, onClick = onRefresh))
        }
        if (onImport != null) {
            add(GroupDialogAction("导入节点", Icons.Rounded.Folder, onClick = onImport))
        }
        if (onEdit != null) {
            add(GroupDialogAction("编辑", Icons.Rounded.Edit, onClick = onEdit))
        }
        add(
            GroupDialogAction(
                label = deleteLabel,
                icon = Icons.Rounded.Delete,
                destructive = true,
                onClick = onDelete
            )
        )
    }
    GroupActionsDialog(
        title = sourceName,
        actions = actions,
        onDismissRequest = onDismissRequest,
    )
}

@Composable
private fun SubscriptionGroupActionRow(
    label: String,
    icon: ImageVector,
    color: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) color else color.copy(alpha = 0.38f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = contentColor)
        Text(text = label, color = contentColor, style = MaterialTheme.typography.bodyLarge)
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
internal fun GroupCard(
    modifier: Modifier,
    name: String,
    subtitle: String?,
    isRefreshing: Boolean,
    updatedAt: Long?,
    expireAt: Long? = null,
    statusText: String? = null,
    selected: Boolean,
    onLongClickLabel: String = "打开节点源操作菜单",
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val muted = colors.onSurfaceVariant
    val now by produceState(System.currentTimeMillis(), updatedAt, expireAt) {
        do {
            value = System.currentTimeMillis()
            delay(60_000L)
        } while (updatedAt != null || expireAt != null)
    }
    Row(
        modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surface)
            .semantics { this.selected = selected }
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = if (isRefreshing) null else onLongClick,
                onClick = onClick
            )
            .pointerInput(Unit) {
                // 横向拖动取消点按和长按，避免滑动误触。
                detectHorizontalDragGestures { _, _ -> }
            }
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(Modifier.weight(1f)) {
            SourceTitle(name, expireAt, now)
            if (subtitle != null) {
                Text(subtitle, color = muted, fontSize = 13.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Crossfade(targetState = isRefreshing, label = "卡片状态") { refreshing ->
            if (refreshing) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                val trailingText = statusText ?: formatRelativeUpdate(updatedAt, now)
                if (trailingText.isNotEmpty()) {
                    Text(trailingText, color = muted, fontSize = 13.sp,
                        lineHeight = 18.sp, maxLines = 1)
                }
            }
        }
        if (selected) {
            Icon(Icons.Rounded.Check, "已选中",
                Modifier.size(24.dp).background(colors.primary, RoundedCornerShape(50)).padding(3.dp),
                tint = colors.onPrimary)
        }
    }
}

@Composable
private fun SourceTitle(name: String, expireAt: Long?, now: Long) {
    val colors = MaterialTheme.colorScheme
    val title = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    if (expireAt == null) {
        Text(name, style = title, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val date = Instant.ofEpochMilli(expireAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    val chip = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        val titleWidth = measurer.measure(name, title, maxLines = 1).size.width
        val dateWidth = measurer.measure(date, chip, maxLines = 1).size.width
        val width = constraints.maxWidth
        val gapAndPadding = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.roundToPx() }
        val fits = width - dateWidth - gapAndPadding >= minOf(titleWidth, (width + 1) / 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.weight(1f, fill = false), style = title, color = colors.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (fits) {
                val color = if (expireAt < now) colors.error else colors.primary
                Text(date, Modifier.background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp), style = chip, color = color, maxLines = 1)
            }
        }
    }
}

internal fun formatRelativeUpdate(updatedAt: Long?, now: Long): String {
    if (updatedAt == null) return ""
    if (Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).year <= 1970) return "未知"
    val minutes = (now - updatedAt) / 60_000L
    val days = minutes / 1440
    return when {
        days >= 365 -> "${days / 365} 年前"
        days >= 30 -> "${days / 30} 个月前"
        days >= 1 -> "$days 天前"
        minutes >= 60 -> "${minutes / 60} 小时前"
        minutes >= 1 -> "$minutes 分钟前"
        else -> "刚刚"
    }
}

internal fun sourceSubtitle(group: NodeGroupSummary): String {
    if (group.subscriptionUrl.isNullOrBlank()) return "本地"
    val total = group.subscriptionTotalBytes?.takeIf { it > 0 } ?: return "远程"
    val upload = group.subscriptionUploadBytes?.coerceAtLeast(0L) ?: 0L
    val download = group.subscriptionDownloadBytes?.coerceAtLeast(0L) ?: 0L
    return "${sourceTraffic(upload.toDouble() + download)} / ${sourceTraffic(total.toDouble())}"
}

private fun sourceTraffic(bytes: Double): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var size = bytes
    var index = 0
    while (size >= 1024 && index < units.lastIndex) {
        size /= 1024
        index++
    }
    return String.format(Locale.US, "%.1f", size).removeSuffix(".0") + units[index]
}
