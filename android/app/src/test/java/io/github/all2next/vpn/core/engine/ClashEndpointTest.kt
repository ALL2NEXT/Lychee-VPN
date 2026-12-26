package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ClashEndpointTest {
    private val first = Node("a", "first", NodeType.SOCKS, "localhost", 1080, "socks://localhost:1080")
    private val second = first.copy(id = "b")
    private val pool = PolicyPool(mapOf("node-a" to first, "node-b" to second), mapOf(
        "proxy" to PolicyGroup("proxy", "GLOBAL", listOf("policy-manual", "policy-auto")),
        "policy-manual" to PolicyGroup("policy-manual", "手动", listOf("node-a", "node-b")),
        "policy-auto" to PolicyGroup("policy-auto", "自动", listOf("node-a", "node-b"), true)
    ))
    private fun snapshot(choice: String) = MockResponse().setBody("""{"proxies":{
        "GLOBAL":{"now":"proxy"},"proxy":{"now":"policy-manual"},
        "policy-manual":{"now":"$choice"},"policy-auto":{"now":"node-b"},
        "node-a":{"history":[]},"node-b":{"history":[{"delay":37}]}
    }}""")

    @Test fun readBackAfterPutAndResolveActualConnectionLeaves() {
        MockWebServer().use { server ->
            server.enqueue(snapshot("node-a"))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot("node-b"))
            server.enqueue(MockResponse().setBody("""{"connections":[{"chains":["node-a","policy-auto"]},
                {"chains":["node-b","policy-manual","proxy"]},{"chains":["direct"]}]}"""))
            val api = ClashEndpoint(server.port, "test")
            val result = api.select(pool, pool.path(GLOBAL_MANUAL, "node-b"))
            assertEquals(second, result.exit())
            assertEquals(mapOf("node-b" to 37), result.delays)
            assertEquals("node-b", result.automatic[GLOBAL_AUTO])
            assertEquals(setOf("node-a", "node-b"), api.activeExits(pool))
            assertEquals("/proxies", server.takeRequest().path)
            val change = server.takeRequest()
            assertEquals("PUT", change.method)
            assertEquals("Bearer test", change.getHeader("Authorization"))
            assertEquals("/proxies/policy-manual", change.path)
            assertEquals("""{"name":"node-b"}""", change.body.readUtf8())
            assertEquals("/proxies", server.takeRequest().path)
        }
    }

    @Test fun subgroupSelectionOnlyUpdatesThatSelector() {
        MockWebServer().use { server ->
            server.enqueue(snapshot("node-a"))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot("node-b"))
            val api = ClashEndpoint(server.port, "test")
            val result = api.select(pool, mapOf("policy-manual" to "node-b"))
            assertEquals("node-b", result.selectors["policy-manual"])
            assertEquals("policy-manual", result.selectors[GLOBAL_SELECTOR])
            assertEquals("/proxies", server.takeRequest().path)
            val change = server.takeRequest()
            assertEquals("PUT", change.method)
            assertEquals("/proxies/policy-manual", change.path)
            assertEquals("""{"name":"node-b"}""", change.body.readUtf8())
            assertEquals("/proxies", server.takeRequest().path)
        }
    }

    @Test fun unconfirmedSwitchRollsBackWithoutReportingRequestedMember() {
        MockWebServer().use { server ->
            server.enqueue(snapshot("node-a"))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(snapshot("node-a"))
            server.enqueue(MockResponse().setResponseCode(204))
            val api = ClashEndpoint(server.port, "test")
            assertThrows(IllegalStateException::class.java) { api.select(pool, pool.path(GLOBAL_MANUAL, "node-b")) }
            repeat(3) { server.takeRequest() }
            assertEquals("""{"name":"node-a"}""", server.takeRequest().body.readUtf8())
        }
    }
}
