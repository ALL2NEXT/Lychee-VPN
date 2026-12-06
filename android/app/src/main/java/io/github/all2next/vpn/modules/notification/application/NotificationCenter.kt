package io.github.all2next.vpn.modules.notification.application

import android.util.Log
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.notification.api.ClientNotification
import io.github.all2next.vpn.modules.notification.api.Notifications
import io.github.all2next.vpn.modules.notification.data.NotificationRemote
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class NotificationCenter(
    private val scope: CoroutineScope,
    private val account: AccountAccess
) : Notifications {
    private val remote = NotificationRemote()

    private val _clientNotifications = MutableStateFlow<List<ClientNotification>>(emptyList())
    override val clientNotifications = _clientNotifications.asStateFlow()
    private val _notificationUnreadCount = MutableStateFlow(0)
    override val notificationUnreadCount = _notificationUnreadCount.asStateFlow()
    private val _isLoadingNotifications = MutableStateFlow(false)
    override val isLoadingNotifications = _isLoadingNotifications.asStateFlow()
    private val _notificationError = MutableStateFlow<String?>(null)
    override val notificationError = _notificationError.asStateFlow()
    private var notificationLoadJob: kotlinx.coroutines.Job? = null
    private var notificationSession: BackendSessionRef? = null
    private var lastNotificationLoadAt = 0L

    override fun refreshClientNotifications(force: Boolean) {
        if (account.isOfflineMode()) {
            clearClientNotifications()
            return
        }
        val session = account.requestSession() ?: run {
            clearClientNotifications()
            return
        }
        if (session !== notificationSession) {
            notificationLoadJob?.cancel()
            notificationSession = session
            lastNotificationLoadAt = 0L
            _clientNotifications.value = emptyList()
            _notificationUnreadCount.value = 0
            _notificationError.value = null
        }
        if (notificationLoadJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationLoadAt < NOTIFICATION_REFRESH_COOLDOWN_MS) return
        lastNotificationLoadAt = now
        _isLoadingNotifications.value = true
        _notificationError.value = null
        notificationLoadJob = scope.launch {
            try {
                remote.getClientNotifications(session).onSuccess { feed ->
                    if (session === account.requestSession()) {
                        _clientNotifications.value = feed.items
                        _notificationUnreadCount.value = feed.unreadCount.coerceAtLeast(0)
                    }
                }.onFailure { error ->
                    if (session === account.requestSession()) {
                        Log.w("NotificationCenter", "Failed to load client notifications", error)
                        _notificationError.value = "通知加载失败，请检查网络后重试。"
                    }
                }
            } finally {
                if (session === notificationSession) _isLoadingNotifications.value = false
            }
        }
    }

    override fun clearClientNotifications() {
        notificationLoadJob?.cancel()
        notificationLoadJob = null
        notificationSession = null
        lastNotificationLoadAt = 0L
        _clientNotifications.value = emptyList()
        _notificationUnreadCount.value = 0
        _isLoadingNotifications.value = false
        _notificationError.value = null
    }

    override fun markClientNotificationRead(notificationId: Long) {
        val session = notificationSession?.takeIf { it === account.requestSession() } ?: return
        val notification = _clientNotifications.value.firstOrNull { it.id == notificationId } ?: return
        if (notification.isRead) return
        _clientNotifications.value = _clientNotifications.value.map { item ->
            if (item.id == notificationId) item.copy(isRead = true) else item
        }
        _notificationUnreadCount.value = (_notificationUnreadCount.value - 1).coerceAtLeast(0)
        scope.launch {
            remote.markClientNotificationRead(session, notificationId).onFailure { error ->
                Log.w("NotificationCenter", "Failed to mark notification as read", error)
                if (session === account.requestSession()) refreshClientNotifications(force = true)
            }
        }
    }

    override fun markAllClientNotificationsRead() {
        val session = notificationSession?.takeIf { it === account.requestSession() } ?: return
        if (_notificationUnreadCount.value <= 0) return
        _clientNotifications.value = _clientNotifications.value.map { it.copy(isRead = true) }
        _notificationUnreadCount.value = 0
        scope.launch {
            remote.markAllClientNotificationsRead(session).onFailure { error ->
                Log.w("NotificationCenter", "Failed to mark all notifications as read", error)
                if (session === account.requestSession()) refreshClientNotifications(force = true)
            }
        }
    }

    private companion object {
        const val NOTIFICATION_REFRESH_COOLDOWN_MS = 30_000L
    }
}
