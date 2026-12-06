package io.github.all2next.vpn.modules.notification.data

import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.withTimeout

internal class NotificationRemote {
    suspend fun getClientNotifications(session: BackendSessionRef, timeoutMs: Long = 10000L): Result<ClientNotificationFeed> {
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).getClientNotifications(
                    session
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notifications_read_failed")
            }
            response
        }
    }

    suspend fun markClientNotificationRead(
        session: BackendSessionRef,
        notificationId: Long,
        timeoutMs: Long = 10000L
    ): Result<Unit> = notificationAction(
        session, path = "api/client/notifications/$notificationId/read",
        timeoutMs = timeoutMs
    )

    suspend fun markAllClientNotificationsRead(session: BackendSessionRef, timeoutMs: Long = 10000L): Result<Unit> =
        notificationAction(
            session, path = "api/client/notifications/read-all",
            timeoutMs = timeoutMs
        )

    private suspend fun notificationAction(session: BackendSessionRef, path: String, timeoutMs: Long): Result<Unit> {
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).markClientNotificationRead(
                    path, session
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notification_mark_read_failed")
            }
        }
    }
}
