package io.github.all2next.vpn.modules.notification.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.notification.api.ClientNotification
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun NotificationCenterContent(
    notifications: List<ClientNotification>,
    unreadCount: Int,
    isLoading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onMarkAllRead: () -> Unit,
    onOpenNotification: (ClientNotification) -> Unit
) {
    Column {
        if (unreadCount > 0 || notifications.isNotEmpty()) {
            SettingsListSectionHeader("通知状态")
            SettingsListRow(
                icon = Icons.Outlined.DoneAll,
                title = if (unreadCount > 0) "全部标为已读" else "全部通知已读",
                subtitle = if (unreadCount > 0) "$unreadCount 条未读通知" else "",
                onClick = onMarkAllRead.takeIf { unreadCount > 0 && !isLoading }
            )
        }

        SettingsListSectionHeader("通知列表")
        if (error != null && notifications.isEmpty()) {
            SettingsListRow(
                icon = Icons.Outlined.Refresh,
                title = "加载失败，点击重试",
                subtitle = error,
                onClick = onRetry
            )
        } else if (isLoading && notifications.isEmpty()) {
            SettingsListRow(
                icon = Icons.Outlined.Notifications,
                title = "正在加载通知…",
                subtitle = "",
                trailingContent = {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            )
        } else if (notifications.isEmpty()) {
            SettingsListRow(
                icon = Icons.Outlined.Notifications,
                title = "暂无通知",
                subtitle = "后台发布的通知会显示在这里。"
            )
        } else {
            if (error != null) {
                Text(
                    text = error,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp
                )
            }
            notifications.forEach { notification ->
                NotificationListRow(notification, onClick = { onOpenNotification(notification) })
            }
        }
    }
}

@Composable
private fun NotificationListRow(
    notification: ClientNotification,
    onClick: () -> Unit
) {
    val subtitle = remember(notification) {
        val details = buildList {
            if (!notification.isRead) add("未读")
            if (notification.level == "important") add("重要")
            notification.publishedAt?.takeIf(String::isNotBlank)?.let {
                add(formatNotificationDate(it))
            }
        }.joinToString(" · ")
        listOf(details, notification.body).filter(String::isNotBlank).joinToString("\n")
    }
    SettingsListRow(
        icon = if (notification.isRead) Icons.Outlined.Notifications else Icons.Outlined.NotificationsActive,
        title = notification.title,
        subtitle = subtitle,
        subtitleMaxLines = 4,
        onClick = onClick
    )
}

private fun formatNotificationDate(value: String): String = runCatching {
    OffsetDateTime.parse(value).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault()))
}.getOrDefault(value)
