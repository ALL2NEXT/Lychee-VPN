package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingModes
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.shared.model.RoutingSettings
import android.app.Application
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator

import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class InboundRoutingConfigTest {
    private val node = Node("sample", "sample", NodeType.SOCKS, "127.0.0.1", 34567, "socks://127.0.0.1:34567")
    private val routing = RoutingSettings(listOf(
        RoutingRule("Block", "Block", RoutingRuleAction.BLOCK, domains = listOf("blocked.example")),
        RoutingRule("Direct", "Direct", RoutingRuleAction.DIRECT, domains = listOf("direct.example")),
        RoutingRule("Proxy", "Proxy", RoutingRuleAction.PROXY, domains = listOf("proxy.example")),
        RoutingRule("IP", "IP", RoutingRuleAction.DIRECT, ips = listOf("203.0.113.8/32"))
    ))

    private fun settings(local: ProxyMode, lan: ProxyMode, enabled: Boolean = true) =
        VpnRuntimeSettings(local, 0, 0,
            lanInbound = LanInboundSettings(port = 20802, enabled = enabled, password = "", proxyMode = lan),
            routingSettings = routing)

    private fun singBox(settings: VpnRuntimeSettings): JsonObject = JsonParser.parseString(
        SingBoxConfigGenerator().generateConfig(
            ConnectionPool.single(node), settings.proxyMode, control = ClashEndpoint(20801, "mode-test"),
            dnsSettings = settings.dnsSettings,
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800),
            lanInbound = settings.lanInbound,
            routingSettings = settings.routingSettings
        )
    ).asJsonObject

    @Test
    fun everyPairUsesOneIdenticalRuleSetAndOnlyChangesDefaultMode() {
        val baseline = singBox(settings(ProxyMode.RULE, ProxyMode.RULE))
        for (phone in ProxyMode.entries) for (lan in ProxyMode.entries) {
            val config = singBox(settings(phone, lan))
            val api = config.getAsJsonObject("experimental").getAsJsonObject("clash_api")
            assertEquals(RoutingModes(phone, lan).name, api["default_mode"].asString)
            export("singbox", phone, lan, config)
            api.addProperty("default_mode", "Rule")
            assertEquals(baseline, config)
        }
        val route = baseline.getAsJsonObject("route")
        val blocked = route.getAsJsonArray("rules").map { it.asJsonObject }
            .single { "blocked.example" in it.toString() }
        assertEquals("reject", blocked["action"].asString)
        assertEquals("and", blocked["mode"].asString)
        val guard = blocked.getAsJsonArray("rules")[0].asJsonObject
        val pairs = guard.getAsJsonArray("rules").map { it.asJsonObject }
        for (pair in RoutingModes.combinations(true)) {
            val tags = pairs.filter { it["clash_mode"].asString == pair.name }.flatMap { it.values("inbound") }
            assertEquals(pair.phone == ProxyMode.RULE, "internal-socks-in" in tags)
            assertEquals(pair.lan == ProxyMode.RULE, "lan-socks-in" in tags)
        }
        assertEquals("proxy", route["final"].asString)
    }

    @Test fun phoneOnlyUsesStandardNamesAndScopesDnsAndRoutes() {
        val config = singBox(settings(ProxyMode.GLOBAL, ProxyMode.RULE, enabled = false))
        assertFalse("lan-socks-in" in config.toString())
        for (section in listOf("route", "dns")) {
            val rules = config.getAsJsonObject(section).getAsJsonArray("rules").map { it.asJsonObject }
            assertEquals("Rule", rules.single { it.hasValue("domain_suffix", "blocked.example") }["clash_mode"].asString)
            assertEquals(setOf("Rule", "Direct", "Global"), rules.mapNotNull { it["clash_mode"]?.asString }.toSet())
        }
    }

    @Test fun disabledFakeIpAndDisabledDnsRoutingDoNotDisableRouteRules() {
        val config = singBox(settings(ProxyMode.DIRECT, ProxyMode.GLOBAL, false).copy(
            dnsSettings = io.github.all2next.vpn.shared.model.DnsSettings(
                directDns = "udp://[2001:db8::1]:5353", fakeDnsEnabled = false, dnsRoutingEnabled = false
            )
        ))
        val dns = config.getAsJsonObject("dns")
        assertFalse("dns-fake" in dns.toString())
        assertFalse("direct.example" in dns.toString())
        assertTrue("direct.example" in config.getAsJsonObject("route").toString())
        val server = dns.getAsJsonArray("servers").map { it.asJsonObject }.single { it["tag"].asString == "dns-direct" }
        assertEquals("2001:db8::1", server["server"].asString)
        assertFalse(server.has("detour"))
        val targets = dns.getAsJsonArray("rules").map { it.asJsonObject }
            .associate { it["clash_mode"].asString to it["server"].asString }
        assertEquals(mapOf("Direct" to "dns-direct", "Rule" to "dns-remote", "Global" to "dns-remote"), targets)
    }

    @Test fun directStartsWithoutNodesOrRemoteResources() {
        val config = SingBoxConfigGenerator().generateConfig(
            ConnectionPool.EMPTY, ProxyMode.DIRECT, control = ClashEndpoint(20801, "mode-test"),
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800),
            routingSettings = routing
        )
        assertFalse("dns-remote" in config || "rule_set" in config || "\"proxy\"" in config)
        File("build/inbound-routing-fixtures/direct.json").apply { parentFile!!.mkdirs() }.writeText(config)
    }

    private fun JsonObject.values(key: String) = getAsJsonArray(key)?.map { it.asString }.orEmpty()
    private fun JsonObject.hasValue(key: String, value: String) = value in values(key)

    private fun export(core: String, local: ProxyMode, lan: ProxyMode, config: JsonObject) {
        val directory = File("build/inbound-routing-fixtures").apply { mkdirs() }
        File(directory, "$core-${local.name}-${lan.name}.json").writeText(config.toString())
    }
}
