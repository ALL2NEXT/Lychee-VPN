package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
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

    private val first = Node("a", "first", NodeType.SOCKS, "localhost", 1080, "socks://localhost:1080")
    private val second = first.copy(id = "b")
    private val pool = PolicyPool(mapOf("node-a" to first, "node-b" to second), mapOf(
        "proxy" to PolicyGroup("proxy", "GLOBAL", listOf("policy-manual")),
        "policy-manual" to PolicyGroup("policy-manual", "全球", listOf("policy-auto", "node-a", "node-b")),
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

    @Test fun countrySwitchSetsChildBeforeGlobalAndReadsBackTheAutomaticExit() {
        val country = "policy-country-JP"
        val policies = pool.copy(groups = mapOf(
            GLOBAL_SELECTOR to PolicyGroup(GLOBAL_SELECTOR, "GLOBAL", listOf(GLOBAL_MANUAL, country)),
            GLOBAL_MANUAL to pool.groups.getValue(GLOBAL_MANUAL),
            GLOBAL_AUTO to pool.groups.getValue(GLOBAL_AUTO),
            country to PolicyGroup(country, "日本", listOf("$country-auto", "node-a", "node-b")),
            "$country-auto" to PolicyGroup("$country-auto", "日本自动选择", listOf("node-a", "node-b"), true)
        ))
        fun state(root: String, child: String) = MockResponse().setBody("""{"proxies":{
            "proxy":{"now":"$root"},"policy-manual":{"now":"policy-auto"},
            "policy-auto":{"now":"node-a"},"$country":{"now":"$child"},
            "$country-auto":{"now":"node-b"},"node-a":{"history":[]},"node-b":{"history":[]}
        }}""")
        MockWebServer().use { server ->
            server.enqueue(state(GLOBAL_MANUAL, "node-a"))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(state(country, "$country-auto"))
            val api = ClashEndpoint(server.port, "test")
            val result = api.select(policies, policies.path(GLOBAL_SELECTOR, country))
            assertEquals(second, result.exit())
            assertEquals("/proxies", server.takeRequest().path)
            val change = server.takeRequest()
            assertEquals("PUT", change.method)
            assertEquals("/proxies/$country", change.path)
            assertEquals("""{"name":"$country-auto"}""", change.body.readUtf8())
            val parent = server.takeRequest()
            assertEquals("/proxies/proxy", parent.path)
            assertEquals("""{"name":"$country"}""", parent.body.readUtf8())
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
