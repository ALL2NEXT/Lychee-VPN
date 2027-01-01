package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.PROXY_SELECTOR_TAG
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingModes
import io.github.all2next.vpn.shared.model.outboundTag
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ClashEndpointTest {
    @Test fun patchUsesBearerAndChecksTheRealModeEvenAfterNoContent() {
        MockWebServer().use { server ->
            val api = ClashEndpoint(server.port, "mode-secret")
            val pair = RoutingModes(ProxyMode.DIRECT, ProxyMode.GLOBAL)
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setBody("""{"mode":"Direct-Global"}"""))
            assertEquals(pair, api.changeModes(pair))
            val patch = server.takeRequest()
            assertEquals("PATCH", patch.method)
            assertEquals("/configs", patch.path)
            assertEquals("Bearer mode-secret", patch.getHeader("Authorization"))
            assertEquals("""{"mode":"Direct-Global"}""", patch.body.readUtf8())
            assertEquals("GET", server.takeRequest().method)
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setBody("""{"mode":"Rule"}"""))
            assertTrue(runCatching { api.changeModes(pair) }.isFailure)
            server.enqueue(MockResponse().setResponseCode(500))
            assertTrue(runCatching { api.changeModes(pair) }.isFailure)
        }
    }

    private val first = Node(
        "a", "first", NodeType.SOCKS, "localhost", 1080, "socks://localhost:1080",
        source = NodeSource.LOCAL_GROUP
    )
    private val second = first.copy(id = "b")
    private val pool = ConnectionPool.fromNodes(
        NodeGroupKey.Region("JP"), "日本", listOf(first, second),
        automatic = false, selectedNodeId = first.id
    )

    private fun snapshot(choice: String, autoExit: String = second.outboundTag) =
        MockResponse().setBody("""{"proxies":{
            "$PROXY_SELECTOR_TAG":{"now":"$choice"},
            "$AUTO_OUTBOUND_TAG":{"now":"$autoExit"},
            "${first.outboundTag}":{"history":[]},
            "${second.outboundTag}":{"history":[{"delay":37}]}
        }}""")

    @Test fun selectorSwitchAndReadBackUseOnlyTheCurrentGroupLeaves() {
        MockWebServer().use { server ->
            server.enqueue(snapshot(first.outboundTag))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot(second.outboundTag))
            server.enqueue(MockResponse().setBody("""{"connections":[{"chains":["${first.outboundTag}"]},
                {"chains":["${second.outboundTag}"]},{"chains":["direct"]}]}"""))
            val api = ClashEndpoint(server.port, "test")
            val result = api.select(pool, second.outboundTag)
            assertEquals(second, result.exit())
            assertEquals(second.outboundTag, result.selectorTarget)
            assertEquals(mapOf(second.outboundTag to 37), result.delays)
            assertEquals(setOf(first.outboundTag, second.outboundTag), api.activeExits(pool))
            assertEquals("/proxies", server.takeRequest().path)
            val change = server.takeRequest()
            assertEquals("PUT", change.method)
            assertEquals("Bearer test", change.getHeader("Authorization"))
            assertEquals("/proxies/proxy", change.path)
            assertEquals("""{"name":"${second.outboundTag}"}""", change.body.readUtf8())
            assertEquals("/proxies", server.takeRequest().path)
        }
    }

    @Test fun automaticModeReadsTheUrlTestExitAndSwitchesOnlyTheProxySelector() {
        MockWebServer().use { server ->
            server.enqueue(snapshot(first.outboundTag))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot(AUTO_OUTBOUND_TAG))
            val api = ClashEndpoint(server.port, "test")
            val result = api.select(pool, AUTO_OUTBOUND_TAG)
            assertTrue(result.automatic)
            assertEquals(second, result.exit())
            server.takeRequest()
            val change = server.takeRequest()
            assertEquals("/proxies/proxy", change.path)
            assertEquals("""{"name":"auto"}""", change.body.readUtf8())
        }
    }

    @Test fun manualModeStillExposesTheLiveUrlTestChoiceForItsVirtualCard() {
        MockWebServer().use { server ->
            server.enqueue(snapshot(first.outboundTag, autoExit = second.outboundTag))
            val result = ClashEndpoint(server.port, "test").read(pool)
            assertEquals(first, result.exit())
            assertEquals(second.outboundTag, result.automaticExit)
            assertEquals(mapOf(second.outboundTag to 37), result.delays)
        }
    }

    @Test fun unconfirmedSwitchRollsBackWithoutReportingTheRequestedTarget() {
        MockWebServer().use { server ->
            server.enqueue(snapshot(first.outboundTag))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot(first.outboundTag))
            server.enqueue(MockResponse().setResponseCode(204))
            val api = ClashEndpoint(server.port, "test")
            assertThrows(IllegalStateException::class.java) {
                api.select(pool, second.outboundTag)
            }
            repeat(3) { server.takeRequest() }
            assertEquals(
                """{"name":"${first.outboundTag}"}""",
                server.takeRequest().body.readUtf8()
            )
        }
    }

    @Test fun emptyPoolIsNeverSentToTheRunningProxySelector() {
        MockWebServer().use { server ->
            val api = ClashEndpoint(server.port, "test")
            assertNull(runCatching {
                api.select(ConnectionPool.EMPTY, PROXY_SELECTOR_TAG)
            }.getOrNull())
            assertEquals(0, server.requestCount)
        }
    }
}
