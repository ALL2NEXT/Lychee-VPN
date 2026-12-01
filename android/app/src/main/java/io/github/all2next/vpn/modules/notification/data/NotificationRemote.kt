package io.github.all2next.vpn.modules.notification.data

import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.api.AccountAccess
import kotlinx.coroutines.withTimeout

internal class NotificationRemote(private val account: AccountAccess) {
    suspend fun getClientNotifications(timeoutMs: Long = 10000L): Result<ClientNotificationFeed> {
        if (account.isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (account.currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).getClientNotifications(
                    accountEndpoint("/api/client/notifications"),
                    account.accountId()
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notifications_read_failed")
            }
            response
        }
    }

    suspend fun markClientNotificationRead(
        notificationId: Long,
        timeoutMs: Long = 10000L
    ): Result<Unit> = notificationAction(
        path = "/api/client/notifications/$notificationId/read",
        timeoutMs = timeoutMs
    )

    suspend fun markAllClientNotificationsRead(timeoutMs: Long = 10000L): Result<Unit> =
        notificationAction(
            path = "/api/client/notifications/read-all",
            timeoutMs = timeoutMs
        )

    private suspend fun notificationAction(path: String, timeoutMs: Long): Result<Unit> {
        if (account.isOfflineMode()) {
            return Result.failure(IllegalStateException("offline_mode_enabled"))
        }
        if (account.currentAccount() == null) {
            return Result.failure(IllegalStateException("account_not_synced"))
        }
        return runCatching {
            val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
                NetworkClient.service(NotificationApi::class.java).markClientNotificationRead(
                    accountEndpoint(path),
                    account.accountId()
                )
            }
            if (!response.ok) {
                throw IllegalStateException(response.error ?: "notification_mark_read_failed")
            }
        }
    }

    private fun accountEndpoint(path: String): String = AppConfig.BACKEND_URL.trimEnd('/') + path
}
