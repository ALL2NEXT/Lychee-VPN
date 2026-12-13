package io.github.all2next.vpn.modules.connection.notification

import android.content.Context
import io.github.all2next.vpn.modules.connection.session.VpnServiceIntent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import io.github.all2next.vpn.shared.model.ProxyMode
import java.util.Locale

internal class VpnNotificationFactory(
    private val service: Context,
    private val notificationIntent: () -> Intent
) {
    fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            AppConfig.NOTIFICATION_CHANNEL_ID,
            service.getString(R.string.vpn_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "VPN服务通知"
            setShowBadge(false)
        }
        service.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun build(
        nodeName: String,
        nodeGroupName: String?,
        proxyMode: ProxyMode,
        requestId: Long,
        trafficRate: RuntimeTrafficRate? = null,
    ): Notification {
        val contentIntent = PendingIntent.getActivity(
            service,
            0,
            notificationIntent().apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val targetProxyMode = proxyMode.opposite()
        val switchModeIntent = serviceAction(3, VpnServiceIntent.ACTION_SET_PROXY_MODE, requestId) {
            putExtra(VpnServiceIntent.EXTRA_PROXY_MODE, targetProxyMode.name)
        }
        val stopIntent = serviceAction(1, VpnServiceIntent.ACTION_STOP, requestId)
        val restartIntent = serviceAction(2, VpnServiceIntent.ACTION_RESTART, requestId)
        val detailLines = listOfNotNull(
            nodeGroupName?.trim()?.takeIf(String::isNotEmpty)?.let { "订阅组：$it" },
            "分流规则：${proxyMode.notificationLabel()}"
        )
        val trafficLine = trafficRate?.toNotificationText() ?: "↑ —  ↓ —"
        return NotificationCompat.Builder(service, AppConfig.NOTIFICATION_CHANNEL_ID)
            .setContentTitle(nodeName)
            .setContentText(trafficLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText((listOf(trafficLine) + detailLines).joinToString("\n")))
            .setSmallIcon(R.drawable.ic_vpn_key)
            .setContentIntent(contentIntent)
            .addAction(
                R.drawable.ic_vpn_key,
                "切换到${targetProxyMode.notificationLabel()}",
                switchModeIntent
            )
            .addAction(R.drawable.ic_vpn_key, "断开连接", stopIntent)
            .addAction(R.drawable.ic_vpn_key, "重置连接", restartIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** 刷新常驻通知中的实时速度和连接信息。 */
    fun update(
        nodeName: String,
        nodeGroupName: String?,
        proxyMode: ProxyMode,
        requestId: Long,
        trafficRate: RuntimeTrafficRate?
    ) {
        val manager = service.getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) {
            manager.notify(AppConfig.NOTIFICATION_ID, build(nodeName, nodeGroupName, proxyMode, requestId, trafficRate))
        }
    }

    private fun RuntimeTrafficRate.toNotificationText(): String =
        "↑ ${uploadBytesPerSecond.toDisplayRate()}  ↓ ${downloadBytesPerSecond.toDisplayRate()}"

    private fun Double.toDisplayRate(): String {
        val rate = coerceAtLeast(0.0)
        val (divisor, unit) = when {
            rate >= 1_000_000_000 -> 1_000_000_000.0 to "GB/s"
            rate >= 1_000_000 -> 1_000_000.0 to "MB/s"
            rate >= 1_000 -> 1_000.0 to "KB/s"
            else -> 1.0 to "B/s"
        }
        val format = if (divisor == 1.0) "%.0f" else "%.1f"
        return "${String.format(Locale.getDefault(), format, rate / divisor)} $unit"
    }

    private fun serviceAction(
        requestCode: Int,
        action: String,
        requestId: Long,
        configure: Intent.() -> Unit = {}
    ): PendingIntent =
        PendingIntent.getService(
            service,
            requestCode,
            Intent(service, service.javaClass).apply {
                this.action = action
                putExtra(VpnServiceIntent.EXTRA_REQUEST_ID, requestId)
                configure()
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun ProxyMode.opposite(): ProxyMode = when (this) {
        ProxyMode.GLOBAL -> ProxyMode.SMART
        ProxyMode.SMART -> ProxyMode.GLOBAL
    }

    private fun ProxyMode.notificationLabel(): String = when (this) {
        ProxyMode.GLOBAL -> "全局"
        ProxyMode.SMART -> "智能"
    }
}
