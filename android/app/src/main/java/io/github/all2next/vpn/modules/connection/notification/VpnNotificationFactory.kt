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
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import io.github.all2next.vpn.modules.connection.session.RuntimeTrafficSnapshot
import io.github.all2next.vpn.shared.util.TrafficUsageFormatter
import io.github.all2next.vpn.shared.model.ProxyMode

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

    private data class Content(
        val route: String,
        val mode: ProxyMode,
        val requestId: Long,
        val startedAt: Long,
        val down: String = "—",
        val up: String = "—",
        val downloaded: String = "—",
        val uploaded: String = "—"
    ) {
        val speeds get() = "↓  $down     ↑  $up"
    }

    private var last: Content? = null

    private fun builder(): NotificationCompat.Builder {
        val contentIntent = PendingIntent.getActivity(
            service, 0,
            notificationIntent().apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(service, AppConfig.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_key)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
    }

    fun connecting(status: String, route: String?, requestId: Long?): Notification {
        last = null
        val notification = builder().setContentTitle(status).setContentText(route).setShowWhen(false)
        if (requestId != null) {
            notification.setProgress(0, 0, true)
                .addAction(R.drawable.ic_vpn_key, "取消", serviceAction(1, VpnServiceIntent.ACTION_STOP, requestId))
        }
        return notification.build()
    }

    fun connected(route: String, mode: ProxyMode, requestId: Long): Notification {
        val content = Content(route, mode, requestId, SystemClock.elapsedRealtime())
        last = content
        return render(content)
    }

    fun updateRoute(route: String, mode: ProxyMode) {
        last?.let { publish(it.copy(route = route, mode = mode)) }
    }

    fun updateTraffic(traffic: RuntimeTrafficSnapshot) {
        val current = last ?: return
        publish(current.copy(
            down = traffic.rate?.downloadBytesPerSecond?.displayRate() ?: "—",
            up = traffic.rate?.uploadBytesPerSecond?.displayRate() ?: "—",
            downloaded = traffic.total?.download?.let(TrafficUsageFormatter::formatBytes) ?: "—",
            uploaded = traffic.total?.upload?.let(TrafficUsageFormatter::formatBytes) ?: "—"
        ))
    }

    private fun publish(content: Content) {
        if (content == last) return
        val manager = service.getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) {
            manager.notify(AppConfig.NOTIFICATION_ID, render(content))
        }
        last = content
    }

    private fun render(content: Content): Notification {
        val target = ProxyMode.entries[(content.mode.ordinal + 1) % ProxyMode.entries.size]
        val id = content.requestId
        val switch = serviceAction(3, VpnServiceIntent.ACTION_SET_PROXY_MODE, id) {
            putExtra(VpnServiceIntent.EXTRA_PROXY_MODE, target.name)
        }
        val elapsed = SystemClock.elapsedRealtime() - content.startedAt
        return builder()
            .setWhen(System.currentTimeMillis() - elapsed)
            .setUsesChronometer(true)
            .setSubText(content.mode.notificationLabel())
            .setContentTitle(content.displayRoute)
            .setContentText(content.speeds)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(views(content, expanded = false))
            .setCustomBigContentView(views(content, expanded = true))
            .addAction(R.drawable.ic_vpn_key, service.getString(R.string.mode_switch, target.notificationLabel()), switch)
            .addAction(R.drawable.ic_vpn_key, "重连", serviceAction(2, VpnServiceIntent.ACTION_RESTART, id))
            .addAction(R.drawable.ic_vpn_key, "断开", serviceAction(1, VpnServiceIntent.ACTION_STOP, id))
            .build()
    }

    private fun views(content: Content, expanded: Boolean) =
        RemoteViews(service.packageName, R.layout.vpn_notification).apply {
            setTextViewText(R.id.vpn_route, content.displayRoute)
            setViewVisibility(R.id.vpn_rates, if (expanded) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.vpn_metrics, if (expanded) View.VISIBLE else View.GONE)
            if (expanded) {
                setTextViewText(R.id.vpn_down_rate, content.down)
                setTextViewText(R.id.vpn_up_rate, content.up)
                setTextViewText(R.id.vpn_down_total, "本次 ${content.downloaded}")
                setTextViewText(R.id.vpn_up_total, "本次 ${content.uploaded}")
            } else {
                setTextViewText(R.id.vpn_rates, content.speeds)
            }
        }

    private fun Double.displayRate(): String =
        TrafficUsageFormatter.formatBytes(toLong()) + "/s"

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

    private val Content.displayRoute: String
        get() = if (mode == ProxyMode.DIRECT) mode.notificationLabel() else route

    private fun ProxyMode.notificationLabel() = service.getString(when (this) {
        ProxyMode.DIRECT -> R.string.mode_direct
        ProxyMode.RULE -> R.string.mode_rule
        ProxyMode.GLOBAL -> R.string.mode_global
    })
}
