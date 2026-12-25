package io.github.all2next.vpn.core.engine.singbox

import io.github.all2next.vpn.shared.model.protocol.*
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.IPv6RoutingMode
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode

class SingBoxConfigParsingTest {
    @Test
    fun normalizesKnownTransportAliases() {
        fun network(name: String) = Parameters(mapOf("type" to name)).transport(false).network
        assertEquals(Network.WS, network("websocket"))
        assertEquals(Network.GRPC, network("gun"))
        assertEquals(Network.HTTPUPGRADE, network("http-upgrade"))
        assertEquals(Network.XHTTP, network("xhttp"))
    }

    @Test
    fun parsesHysteriaPortRangesWithoutChangingSinglePorts() {
        val spec = ProtocolInput.uri("hysteria2://secret@example.com:443,1000-2000?sni=x").normalize()
        assertEquals(listOf("443", "1000-2000"), (spec.protocol as ProtocolOptions.Hysteria2).ports)
    }

    @Test
    fun parsesTypedJsonValuesSafely() {
        val params = Parameters(JsonParser.parseString("""{"enabled":"yes","count":"7"}""").asJsonObject.fields())
        assertEquals(true, params.bool("enabled"))
        assertEquals(7, params.int("count"))
        assertNull(params.int("missing"))
    }

    @Test
    fun batchUrlTestConfigEnablesClashApiForKernelDelayTest() {
        val nodes = listOf(
            Node("node-a", "A", NodeType.SOCKS, "127.0.0.1", 10001, "socks://127.0.0.1:10001"),
            Node("node-b", "B", NodeType.SOCKS, "127.0.0.1", 10002, "socks://127.0.0.1:10002")
        )
        val result = JsonParser.parseString(
            SingBoxConfigGenerator().generateUrlTestBatchConfig(
                nodes = nodes,
                endpoints = listOf(
                    LocalSocksEndpoint.unauthenticated(21000),
                    LocalSocksEndpoint.unauthenticated(21001)
                ),
                clashApiPort = 21002
            )
        ).asJsonObject

        val inbounds = result.getAsJsonArray("inbounds").map { it.asJsonObject }
        val rules = result.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
        val outboundTags = result.getAsJsonArray("outbounds").map { it.asJsonObject.get("tag").asString }
        assertEquals(listOf(21000, 21001), inbounds.map { it.get("listen_port").asInt })
        assertEquals("urltest-in-1", rules[1].getAsJsonArray("inbound")[0].asString)
        assertEquals("node-b", rules[1].get("outbound").asString)
        assertEquals(listOf("node-a", "node-b", "direct"), outboundTags)
        assertEquals(
            "127.0.0.1:21002",
            result.getAsJsonObject("experimental").getAsJsonObject("clash_api")
                .get("external_controller").asString
        )
    }

    @Test
    fun composeUrlTestBatchConfigKeepsExperimentalAndAddsInboundRoutes() {
        val nodes = listOf(
            Node("node-a", "A", NodeType.SOCKS, "127.0.0.1", 10001, "socks://127.0.0.1:10001"),
            Node("node-b", "B", NodeType.SOCKS, "127.0.0.1", 10002, "socks://127.0.0.1:10002")
        )
        val base = JsonParser.parseString(
            """{"dns":{"servers":[]},"inbounds":[],"outbounds":[
                {"type":"socks","tag":"node-a"},{"type":"socks","tag":"node-b"},
                {"type":"direct","tag":"direct"}],
                "route":{"final":"direct"},"experimental":{"clash_api":{"external_controller":"127.0.0.1:21002"}}}"""
        ).asJsonObject
        val result = JsonParser.parseString(
            SingBoxConfigGenerator().composeUrlTestBatchConfig(
                base,
                nodes,
                listOf(
                    LocalSocksEndpoint.unauthenticated(21000),
                    LocalSocksEndpoint.unauthenticated(21001)
                )
            )
        ).asJsonObject

        val rules = result.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
        assertEquals("urltest-in-1", rules[1].getAsJsonArray("inbound")[0].asString)
        assertEquals("node-b", rules[1].get("outbound").asString)
        assertEquals("direct", result.getAsJsonObject("route").get("final").asString)
        assertTrue(result.has("experimental"))
    }

    @Test
    fun dnsServersUseSingBox114DomainResolverFormat() {
        val method = SingBoxConfigGenerator::class.java.getDeclaredMethod(
            "createDnsConfig",
            ProxyMode::class.java,
            List::class.java,
            IPv6RoutingMode::class.java,
            DnsSettings::class.java,
            Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val dns = method.invoke(
            SingBoxConfigGenerator(),
            ProxyMode.GLOBAL,
            emptyList<String>(),
            IPv6RoutingMode.DISABLED,
            DnsSettings(),
            false
        ) as com.google.gson.JsonObject

        val direct = dns.getAsJsonArray("servers")[1].asJsonObject
        assertFalse(direct.has("strategy"))
        assertFalse(direct.has("domain_strategy"))
        assertEquals(
            "dns-local",
            direct.getAsJsonObject("domain_resolver").get("server").asString
        )
    }
}
