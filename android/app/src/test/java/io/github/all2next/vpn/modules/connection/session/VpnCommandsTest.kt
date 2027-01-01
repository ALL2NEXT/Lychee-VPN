package io.github.all2next.vpn.modules.connection.session

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.VpnState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class VpnCommandsTest {
    @Test fun foregroundServiceExceptionRollsBackAndAllowsADifferentStart() {
        val lifecycle = ServiceManager.connection
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startForegroundService(service: Intent): ComponentName {
                throw IllegalStateException("injected foreground failure")
            }
        }
        val id = checkNotNull(lifecycle.beginPreparation())
        val node = Node("fixture", "Fixture", NodeType.SOCKS, "localhost", 1080, "socks5://localhost:1080")
        VpnCommands.startVpn(context, id, io.github.all2next.vpn.shared.model.ConnectionTarget(
            group = null, nodeId = node.id, automatic = false
        ))
        assertEquals(VpnState.DISCONNECTED, lifecycle.vpnState.value)
        assertEquals(ConnectionProblem.SERVICE_START_FAILED, lifecycle.feedback.value?.problem)
        assertNull(lifecycle.acceptStart(id))
        val retry = checkNotNull(lifecycle.beginPreparation())
        assertNotEquals(id, retry)
        lifecycle.finishPreparation(retry)
    }
}
