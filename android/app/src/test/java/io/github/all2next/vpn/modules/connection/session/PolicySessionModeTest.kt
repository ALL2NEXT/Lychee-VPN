package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.ClashEndpoint
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.shared.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PolicySessionModeTest {
    @Test fun orderedChangesReadBackBothInboundsAndRecoverFromLostResponses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            MockWebServer().use { server ->
                val connection = ConnectionLifecycle(backgroundScope)
                val id = checkNotNull(connection.beginServiceStart(restore = true))
                val pool = PolicyPool.single(Node("id", "test", NodeType.SOCKS, "localhost", 1080, "socks://localhost:1080"))
                val runtime = PolicyRuntime(pool, emptyMap(), emptyMap(), emptyMap())
                assertTrue(connection.connected(id, runtime))
                val since = connection.connectedSince.value
                val saved = mutableListOf<String>()
                val inventory = object : ConnectionNodeInventory {
                    override fun observe(standaloneId: String?) = emptyFlow<Pair<PolicyPool, PolicySettings>>()
                    override suspend fun load(settings: PolicySettings, standaloneId: String?) = pool
                    override suspend fun saveDirect(id: String, group: NodeGroupKey) = error("unexpected selection")
                    override suspend fun saveSelectors(selectors: Map<String, String>) = error("unexpected selection")
                }
                val session = PolicySession(id, ClashEndpoint(server.port, "test"), inventory, pool, PolicySettings(),
                    null, connection, RoutingModes(ProxyMode.RULE, ProxyMode.RULE), { saved.add(it.name) }) { _, _ -> }
                val job = session.start(backgroundScope)
                val change = checkNotNull(connection.changeMode)
                fun mode(name: String) = server.enqueue(MockResponse().setBody("""{"mode":"$name"}"""))
                fun patch(before: String, after: String, status: Int = 204) {
                    mode(before)
                    server.enqueue(MockResponse().setResponseCode(status))
                    mode(after)
                }
                patch("Rule", "Direct-Rule")
                patch("Direct-Rule", "Direct-Global")
                patch("Direct-Global", "Rule-Global")
                change(ProxyMode.DIRECT, false)
                change(ProxyMode.GLOBAL, true)
                change(ProxyMode.RULE, false)
                runCurrent()
                assertEquals(listOf("Direct-Rule", "Direct-Global", "Rule-Global"), saved)
                patch("Rule-Global", "Rule-Global", 500)
                change(ProxyMode.DIRECT, true)
                runCurrent()
                assertEquals(3, saved.size)
                assertEquals(ConnectionProblem.MODE_FAILED, connection.feedback.value?.problem)
                patch("Rule-Global", "Global", 500)
                change(ProxyMode.GLOBAL, false)
                runCurrent()
                assertEquals("Global", saved.last())
                assertEquals(since, connection.connectedSince.value)
                assertSame(runtime, connection.runtime.value)
                assertNull(connection.serviceStop.value)
                assertEquals(VpnState.CONNECTED, connection.vpnState.value)
                job.cancelAndJoin()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
