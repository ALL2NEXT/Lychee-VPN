package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.ClashEndpoint
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingModes
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.model.outboundTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.ExperimentalCoroutinesApi as CoroutinesExperimental
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeSessionTest {
    private val group = NodeGroupKey.Region("JP")
    private val first = Node(
        "a", "first", NodeType.SOCKS, "localhost", 1080, "socks://localhost:1080",
        source = NodeSource.LOCAL_GROUP
    )
    private val second = first.copy(id = "b", name = "second")
    private val pool = ConnectionPool.fromNodes(
        group, "日本", listOf(first, second), automatic = false, selectedNodeId = first.id
    )

    @Test fun orderedModeChangesReadBackBothInboundsAndRecoverFromLostResponses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            MockWebServer().use { server ->
                val connection = ConnectionLifecycle(backgroundScope)
                val id = checkNotNull(connection.beginServiceStart(restore = true))
                val runtime = ConnectionRuntime(pool, first.outboundTag)
                assertTrue(connection.connected(id, runtime))
                val since = connection.connectedSince.value
                val saved = mutableListOf<String>()
                val inventory = inventory()
                val session = RuntimeSession(
                    id = id,
                    api = ClashEndpoint(server.port, "test"),
                    inventory = inventory,
                    pool = pool,
                    settings = ConnectionSettings(selectedGroup = group),
                    activeGroup = group,
                    standaloneId = null,
                    connection = connection,
                    modes = RoutingModes(ProxyMode.RULE, ProxyMode.RULE),
                    saveModes = { saved.add(it.name) },
                    onRoute = { _, _ -> }
                )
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
                job.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun manualAndUrlTestSelectionOnlyUpdateTheRunningSelector() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            MockWebServer().use { server ->
                fun state(selector: String, autoExit: String = first.outboundTag) =
                    MockResponse().setBody("""{"proxies":{
                        "proxy":{"now":"$selector"},
                        "auto":{"now":"$autoExit"},
                        "${first.outboundTag}":{"history":[]},
                        "${second.outboundTag}":{"history":[]}
                    }}""")
                val connection = ConnectionLifecycle(backgroundScope)
                val id = checkNotNull(connection.beginServiceStart(restore = true))
                assertTrue(connection.connected(id, ConnectionRuntime(pool, first.outboundTag)))
                val savedStates = mutableListOf<Triple<NodeGroupKey, String?, Boolean>>()
                val inventory = inventory { group, node, automatic ->
                    savedStates += Triple(group, node, automatic)
                }
                val session = RuntimeSession(
                    id, ClashEndpoint(server.port, "test"), inventory, pool,
                    ConnectionSettings(selectedGroup = group), group, null, connection,
                    RoutingModes(ProxyMode.RULE), {}, { _, _ -> }
                )

                server.enqueue(state(first.outboundTag))
                server.enqueue(MockResponse().setResponseCode(204))
                server.enqueue(state(second.outboundTag))
                server.enqueue(MockResponse().setBody("""{"connections":[]}"""))
                val manual = session.select(
                    ConnectionTarget(group = group, nodeId = second.id, automatic = false)
                )
                assertEquals(second, manual.exit())
                assertEquals(Triple(group, second.id, false), savedStates.last())
                assertEquals(4, server.requestCount)

                server.enqueue(state(second.outboundTag))
                server.enqueue(MockResponse().setResponseCode(204))
                server.enqueue(state(AUTO_OUTBOUND_TAG, autoExit = first.outboundTag))
                server.enqueue(MockResponse().setBody("""{"connections":[]}"""))
                val automatic = session.select(
                    ConnectionTarget(group = group, automatic = true)
                )
                assertTrue(automatic.automatic)
                assertEquals(first, automatic.exit())
                assertEquals(Triple(group, first.id, true), savedStates.last())
                assertEquals(8, server.requestCount)
                assertNull(connection.serviceStop.value)
                assertEquals(VpnState.CONNECTED, connection.vpnState.value)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun inventory(
        onSave: suspend (NodeGroupKey, String?, Boolean) -> Unit = { _, _, _ -> }
    ) = object : ConnectionNodeInventory {
        override suspend fun load(
            settings: ConnectionSettings,
            target: ConnectionTarget?
        ) = pool

        override fun observe(group: NodeGroupKey, standaloneId: String?) =
            emptyFlow<Pair<ConnectionPool, ConnectionSettings>>()

        override suspend fun saveConnectionState(
            group: NodeGroupKey,
            nodeId: String?,
            automatic: Boolean
        ) = onSave(group, nodeId, automatic)
    }
}
