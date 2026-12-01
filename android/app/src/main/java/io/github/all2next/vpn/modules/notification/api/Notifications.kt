package io.github.all2next.vpn.modules.notification.api

import kotlinx.coroutines.flow.StateFlow

internal interface Notifications {
    val clientNotifications: StateFlow<List<ClientNotification>>
    val notificationUnreadCount: StateFlow<Int>
    val isLoadingNotifications: StateFlow<Boolean>
    val notificationError: StateFlow<String?>

    fun refreshClientNotifications(force: Boolean = false)
    fun clearClientNotifications()
    fun markClientNotificationRead(notificationId: Long)
    fun markAllClientNotificationsRead()
}
