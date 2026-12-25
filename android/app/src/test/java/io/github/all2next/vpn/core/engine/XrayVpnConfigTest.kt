package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.SocksCredentials

import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.IPv6RoutingMode
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.github.all2next.vpn.shared.model.SmartRoutingDomainStrategy
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import io.github.all2next.vpn.core.engine.xray.XrayVpnConfig
import io.github.all2next.vpn.core.engine.xray.XrayConfigGenerator

import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class XrayVpnConfigTest {
    private val node = Node("sample", "sample", NodeType.SOCKS, "127.0.0.1", 34567, "socks://127.0.0.1:34567")
    private fun base(): JsonObject = JsonParser.parseString("""
        {"inbounds":[{"listen":"127.0.0.1","port":20800,"protocol":"socks","settings":{"udp":true},
        "sniffing":{"enabled":true,"routeOnly":true,"destOverride":["http","tls","quic"]}}],
        "outbounds":[{"protocol":"socks","settings":{"servers":[{"address":"127.0.0.1","port":34567}]}},
        {"protocol":"freedom","tag":"direct"},{"protocol":"blackhole","tag":"block"}]}
    """).asJsonObject

    private fun request(mode: ProxyMode, ipv6: IPv6RoutingMode) = CoreRequest(node, 20800,
        VpnRuntimeSettings(mode, ipv6, 0, 0))

    @Test fun vpnUsesHevSocksInboundAndRoutesDnsBeforePrivateNetworks() {
        val result = JsonParser.parseString(XrayVpnConfig.compose(base(), request(ProxyMode.GLOBAL, IPv6RoutingMode.DISABLED))).asJsonObject
        val inputs = result.getAsJsonArray("inbounds").map { it.asJsonObject }
        assertEquals(1, inputs.count { it.get("protocol").asString == "socks" })
        assertEquals(setOf("internal-socks-in"), inputs.map { it.get("tag").asString }.toSet())
        val rules = result.getAsJsonObject("routing").getAsJsonArray("rules")
        assertEquals("dns-out", rules[0].asJsonObject.get("outboundTag").asString)
        assertEquals("53", rules[0].asJsonObject.get("port").asString)
        assertEquals("proxy", result.getAsJsonArray("outbounds")[0].asJsonObject.get("tag").asString)
        assertFalse(rules.any { it.asJsonObject.has("network") })
        val dns = result.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "dns-out" }.asJsonObject
        val dnsSettings = dns.getAsJsonObject("settings")
        assertFalse(dnsSettings.has("nonIPQuery"))
        val dnsRules = dnsSettings.getAsJsonArray("rules")
        assertEquals("hijack", dnsRules[0].asJsonObject.get("action").asString)
        assertEquals("1,28", dnsRules[0].asJsonObject.get("qType").asString)
        assertEquals("direct", dnsRules[1].asJsonObject.get("action").asString)
        assertEquals("proxy", dns.getAsJsonObject("streamSettings").getAsJsonObject("sockopt").get("dialerProxy").asString)
        assertNotEquals("172.19.0.2", dns.getAsJsonObject("settings").get("address").asString)
        val direct = result.getAsJsonArray("outbounds").first { it.asJsonObject.get("tag").asString == "direct" }.asJsonObject
        assertFalse(direct.getAsJsonObject("settings")?.has("targetStrategy") == true)
        assertTrue(direct.getAsJsonObject("streamSettings").getAsJsonObject("sockopt").has("domainStrategy"))
        assertFalse(result.toString().contains("bridge"))
    }

    @Test fun vpnSocksInboundRequiresSessionCredentials() {
        val authenticated = request(ProxyMode.GLOBAL, IPv6RoutingMode.DISABLED).copy(
            endpoint = LocalSocksEndpoint("127.0.0.1", 20800, SocksCredentials("vpn", "secret"))
        )
        val source = base()
        source.getAsJsonArray("inbounds")[0].asJsonObject.getAsJsonObject("settings").apply {
            addProperty("auth", "password")
            add("accounts", com.google.gson.JsonArray().apply {
                add(JsonObject().apply { addProperty("user", "vpn"); addProperty("pass", "secret") })
            })
        }
        val result = JsonParser.parseString(XrayVpnConfig.compose(source, authenticated)).asJsonObject
        val settings = result.getAsJsonArray("inbounds")[0].asJsonObject.getAsJsonObject("settings")
        assertEquals("password", settings.get("auth").asString)
        assertEquals("vpn", settings.getAsJsonArray("accounts")[0].asJsonObject.get("user").asString)
    }

    @Test fun vpnDnsTrafficUsesTheHevOwnedSocksInbound() {
        val result = JsonParser.parseString(
            XrayVpnConfig.compose(base(), request(ProxyMode.GLOBAL, IPv6RoutingMode.DISABLED))
        ).asJsonObject
        val dnsRule = result.getAsJsonObject("routing").getAsJsonArray("rules")[0].asJsonObject
        assertEquals(listOf("internal-socks-in"), dnsRule.getAsJsonArray("inboundTag").map { it.asString })
        assertFalse(result.toString().contains("tun-in"))
    }

    @Test fun exitIpChecksPrecedeCustomDirectRules() {
        val sample = request(ProxyMode.SMART, IPv6RoutingMode.DISABLED)
        val routing = SmartRoutingSettings(listOf(SmartRoutingSettings.custom(
            "Direct test", SmartRoutingRuleType.CUSTOM_DOMAIN, SmartRoutingRuleAction.DIRECT, listOf("baidu.com")
        )))
        val configured = sample.copy(settings = requireNotNull(sample.settings).copy(smartRoutingSettings = routing))
        val result = JsonParser.parseString(XrayVpnConfig.compose(base(), configured)).asJsonObject
        val rules = result.getAsJsonObject("routing").getAsJsonArray("rules").map { it.asJsonObject }
        val index = rules.indexOfFirst { candidate ->
            candidate.getAsJsonArray("domain")?.any { it.asString == "full:ipwho.is" } == true
        }
        assertTrue(index >= 0)
        assertEquals("proxy", rules[index].get("outboundTag").asString)
        val domesticIndex = rules.indexOfFirst { candidate ->
            candidate.getAsJsonArray("domain")?.any { it.asString == "domain:baidu.com" } == true
        }
        assertTrue(domesticIndex > index)
    }

    @Test fun headlessProbeNeverAcquiresTun() {
        val result = JsonParser.parseString(XrayVpnConfig.compose(base(), CoreRequest(node, 20800))).asJsonObject
        assertEquals(1, result.getAsJsonArray("inbounds").size())
        assertFalse(result.has("dns"))
    }

    @Test fun websocketHostUsesTheDedicatedXraySetting() {
        val websocketNode = Node(
            "websocket", "WebSocket", NodeType.VLESS, "server.example", 443,
            "vless://00000000-0000-0000-0000-000000000001@server.example:443?type=ws&host=edge.example.com&path=%2Fws#WebSocket"
        )
        val result = JsonParser.parseString(
            XrayConfigGenerator().generateTestConfig(websocketNode, 20800)
        ).asJsonObject
        val websocket = result.getAsJsonArray("outbounds")[0].asJsonObject
            .getAsJsonObject("streamSettings").getAsJsonObject("wsSettings")

        assertEquals("edge.example.com", websocket.get("host").asString)
        assertFalse(websocket.has("headers"))
    }

    @Test fun batchUrlTestMapsEachSocksInboundToItsOwnOutbound() {
        val second = base().apply {
            getAsJsonArray("inbounds")[0].asJsonObject.addProperty("port", 20801)
            getAsJsonArray("outbounds")[0].asJsonObject
                .getAsJsonObject("settings").getAsJsonArray("servers")[0].asJsonObject
                .addProperty("address", "127.0.0.2")
        }
        val targetUrl = "https://example.com/generate_204"
        val result = JsonParser.parseString(
            XrayVpnConfig.composeUrlTestBatch(listOf(base(), second), targetUrl)
        ).asJsonObject

        val inbounds = result.getAsJsonArray("inbounds").map { it.asJsonObject }
        val outbounds = result.getAsJsonArray("outbounds").map { it.asJsonObject }
        val rules = result.getAsJsonObject("routing").getAsJsonArray("rules").map { it.asJsonObject }
        assertEquals(listOf(20800, 20801), inbounds.map { it.get("port").asInt })
        assertEquals(listOf("urltest-in-0", "urltest-in-1"), inbounds.map { it.get("tag").asString })
        assertEquals(listOf("urltest-out-0", "urltest-out-1"), outbounds.map { it.get("tag").asString })
        assertEquals("urltest-in-1", rules[1].getAsJsonArray("inboundTag")[0].asString)
        assertEquals("urltest-out-1", rules[1].get("outboundTag").asString)
        val observatory = result.getAsJsonObject("observatory")
        assertEquals(
            listOf("urltest-out-0", "urltest-out-1"),
            observatory.getAsJsonArray("subjectSelector").map { it.asString }
        )
        assertEquals(targetUrl, observatory.get("probeURL").asString)
        assertEquals("24h", observatory.get("probeInterval").asString)
        assertTrue(observatory.get("enableConcurrency").asBoolean)
    }

    @Test fun smartModeBuildsWithAnEmptyRuleProfile() {
        val result = JsonParser.parseString(
            XrayVpnConfig.compose(base(), request(ProxyMode.SMART, IPv6RoutingMode.DISABLED))
        ).asJsonObject
        assertFalse(result.toString().contains("geosite:"))
        assertTrue(result.has("dns"))
    }

    @Test fun exportsEveryModeForPinnedXrayValidation() {
        val snapshot = JsonParser.parseString(File("src/test/resources/routes-cn.json").readText()).asJsonObject
        val directProfile = SmartRoutingSettings(
            rules = listOf(SmartRoutingSettings.custom(
                "Direct CIDR fixture", SmartRoutingRuleType.CUSTOM_IP, SmartRoutingRuleAction.DIRECT,
                listOf(snapshot.getAsJsonArray("ips")[0].asString)
            )),
            domainStrategy = SmartRoutingDomainStrategy.IP_IF_NON_MATCH
        )
        val destination = File("build/native-config-fixtures").apply { mkdirs() }
        ProxyMode.entries.forEach { mode ->
            IPv6RoutingMode.entries.forEach { ipv6 ->
                val sample = request(mode, ipv6)
                val configured = if (mode == ProxyMode.SMART) {
                    sample.copy(settings = requireNotNull(sample.settings).copy(smartRoutingSettings = directProfile))
                } else sample
                val json = XrayVpnConfig.compose(base(), configured)
                File(destination, "${mode.name}-${ipv6.name}.json").writeText(json)
            }
        }
    }
}
