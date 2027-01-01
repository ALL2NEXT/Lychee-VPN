package io.github.all2next.vpn.modules.connection.notification

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.github.all2next.vpn.R
import io.github.all2next.vpn.core.engine.CoreTraffic
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import io.github.all2next.vpn.modules.connection.session.RuntimeTrafficSnapshot
import io.github.all2next.vpn.shared.model.ProxyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VpnNotificationFactoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val factory by lazy { VpnNotificationFactory(app) { Intent("test.home") }.apply { createChannel() } }
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private fun latest() = manager.activeNotifications.single().notification

    @Test fun connectingOffersOnlyCancel() {
        val notice = factory.connecting("正在重连…", "Tokyo", 1)
        assertEquals("取消", notice.actions.single().title)
        assertFalse(notice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(factory.connecting("正在停止…", null, null).actions.isNullOrEmpty())
    }

    @Test fun collapsedShowsSpeedsAndExpandedSeparatesSessionTotals() {
        val notice = factory.connected("Tokyo", ProxyMode.RULE, 1)
        assertTrue(notice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(listOf(app.getString(R.string.mode_switch, app.getString(R.string.mode_global)), "重连", "断开"), notice.actions.map { it.title })
        factory.updateTraffic(RuntimeTrafficSnapshot(RuntimeTrafficRate(50.0, 2048.0), CoreTraffic(300, 4096)))
        val updated = latest()
        val compact = updated.contentView.apply(app, FrameLayout(app))
        assertEquals("Tokyo", compact.text(R.id.vpn_route))
        assertEquals(app.getString(R.string.vpn_connected), compact.text(R.id.vpn_state))
        assertEquals(View.GONE, compact.findViewById<View>(R.id.vpn_metrics).visibility)
        assertTrue(compact.text(R.id.vpn_rates).contains("↓  2.00 KB/s"))
        val expanded = updated.bigContentView.apply(app, FrameLayout(app))
        assertEquals(View.VISIBLE, expanded.findViewById<View>(R.id.vpn_metrics).visibility)
        assertEquals("50 B/s", expanded.text(R.id.vpn_up_rate))
        assertEquals("本次 300 B", expanded.text(R.id.vpn_up_total))
        assertEquals("本次 4.00 KB", expanded.text(R.id.vpn_down_total))
    }

    @Test @Config(qualifiers = "night")
    fun trafficUpdatesKeepTimerInNightMode() {
        val notice = factory.connected("Tokyo", ProxyMode.GLOBAL, 2)
        assertEquals(app.getString(R.string.mode_switch, app.getString(R.string.mode_direct)), notice.actions.first().title)
        factory.updateTraffic(RuntimeTrafficSnapshot(RuntimeTrafficRate(25.0, 35.0), CoreTraffic(200, 300)))
        val updated = latest()
        val view = updated.bigContentView.apply(app, FrameLayout(app))
        assertEquals("Tokyo", view.text(R.id.vpn_route))
        assertEquals("35 B/s", view.text(R.id.vpn_down_rate))
        assertEquals("本次 300 B", view.text(R.id.vpn_down_total))
        assertTrue(kotlin.math.abs(notice.`when` - updated.`when`) < 100L)
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
}
