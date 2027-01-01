package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.ProxyCore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnSessionReloadTest {
    private val endpoint = LocalSocksEndpoint.unauthenticated(21000)
    private val control = ClashEndpoint(21001, "reload-test")

    private class FakeCore(
        override val endpoint: LocalSocksEndpoint,
        private val traffic: CoreTraffic,
        private val onClose: () -> Unit
    ) : CoreSession {
        override val core = ProxyCore.SING_BOX
        var closed = false
        override fun officialTraffic() = traffic
        override fun close() {
            closed = true
            onClose()
        }
    }

    private class FakeAdapter : TunAdapterSession {
        var closed = false
        override fun traffic() = CoreTraffic(1, 2)
        override fun close() {
            closed = true
        }
    }

    @Test fun hevCrossGroupReplacementKeepsTheAdapterOpenAndPreservesCounters() = runTest {
        val old = FakeCore(endpoint, CoreTraffic(10, 20)) {}
        val replacement = FakeCore(endpoint, CoreTraffic(3, 4)) {}
        val adapter = FakeAdapter()
        val running = RunningVpnSession(old, adapter, control) {}

        running.replaceCore(
            startReplacement = { replacement },
            startFallback = { error("fallback must not start") },
            onFinished = {}
        )
        assertTrue(old.closed)
        assertFalse(adapter.closed)
        assertFalse(running.coreTun)
        assertEquals(CoreTraffic(13, 24), running.officialTraffic())
        assertSame(endpoint, running.endpoint)
        assertEquals(control, running.control)

        running.close()
        assertTrue(replacement.closed)
        assertTrue(adapter.closed)
    }

    @Test fun hevCrossGroupFailureRollsBackWithoutClosingTheAdapter() = runTest {
        val old = FakeCore(endpoint, CoreTraffic(1, 1)) {}
        val restored = FakeCore(endpoint, CoreTraffic(2, 2)) {}
        val adapter = FakeAdapter()
        val running = RunningVpnSession(old, adapter, control) {}

        val failure = runCatching {
            running.replaceCore(
                startReplacement = { error("invalid replacement") },
                startFallback = { restored },
                onFinished = {}
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(old.closed)
        assertFalse(restored.closed)
        assertFalse(adapter.closed)
        assertTrue(running.usable)
        assertFalse(running.coreTun)
        assertEquals(CoreTraffic(3, 3), running.officialTraffic())

        running.close()
        assertTrue(restored.closed)
        assertTrue(adapter.closed)
    }

    @Test fun nativeTunCrossGroupReplacementKeepsTheHostTunnelOpen() = runTest {
        var hostClosed = false
        val old = FakeCore(endpoint, CoreTraffic(10, 20)) {}
        val replacement = FakeCore(endpoint, CoreTraffic(3, 4)) {}
        val running = RunningVpnSession(old, null, control) { hostClosed = true }

        running.replaceCore(
            startReplacement = { replacement },
            startFallback = { error("fallback must not start") },
            onFinished = {}
        )
        assertTrue(old.closed)
        assertFalse(replacement.closed)
        assertFalse(hostClosed)
        assertTrue(running.coreTun)
        assertTrue(running.usable)
        assertEquals(CoreTraffic(13, 24), running.officialTraffic())
        assertSame(endpoint, running.endpoint)
        assertEquals(control, running.control)

        running.close()
        assertTrue(replacement.closed)
        assertFalse(hostClosed)
    }

    @Test fun nativeTunCrossGroupFailureRollsBackWithoutClosingTheHostTunnel() = runTest {
        var hostClosed = false
        val old = FakeCore(endpoint, CoreTraffic(1, 1)) {}
        val restored = FakeCore(endpoint, CoreTraffic(2, 2)) {}
        val running = RunningVpnSession(old, null, control) { hostClosed = true }

        val failure = runCatching {
            running.replaceCore(
                startReplacement = { error("invalid replacement") },
                startFallback = { restored },
                onFinished = {}
            )
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(old.closed)
        assertFalse(restored.closed)
        assertFalse(hostClosed)
        assertTrue(running.coreTun)
        assertTrue(running.usable)
        assertEquals(CoreTraffic(3, 3), running.officialTraffic())

        running.close()
        assertTrue(restored.closed)
        assertFalse(hostClosed)
    }

    @Test fun fatalRollbackFailureClosesTheDataPlane() = runTest {
        val old = FakeCore(endpoint, CoreTraffic(0, 0)) {}
        val adapter = FakeAdapter()
        var fatalClose = false
        val running = RunningVpnSession(old, adapter, control) { fatalClose = true }
        runCatching {
            running.replaceCore(
                startReplacement = { error("replacement failed") },
                startFallback = { error("rollback failed") },
                onFinished = {}
            )
        }
        assertTrue(adapter.closed)
        assertTrue(fatalClose)
        assertFalse(running.usable)
    }

    @Test fun nativeTunFatalRollbackFailureClosesTheHostTunnel() = runTest {
        var hostClosed = false
        val old = FakeCore(endpoint, CoreTraffic(0, 0)) {}
        val running = RunningVpnSession(old, null, control) { hostClosed = true }
        runCatching {
            running.replaceCore(
                startReplacement = { error("replacement failed") },
                startFallback = { error("rollback failed") },
                onFinished = {}
            )
        }
        assertTrue(hostClosed)
        assertFalse(running.usable)
    }
}
