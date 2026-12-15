package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.IPv6RoutingMode
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import android.app.Application
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.engine.xray.XrayVpnConfig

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
    private val routing = SmartRoutingSettings(listOf(
        SmartRoutingSettings.custom("Legacy domain", SmartRoutingRuleType.DOMESTIC_DOMAIN,
            SmartRoutingRuleAction.DIRECT, listOf("unused.example")),
        SmartRoutingSettings.custom("Legacy IP", SmartRoutingRuleType.DOMESTIC_IP,
            SmartRoutingRuleAction.DIRECT, listOf("192.0.2.1/32")),
        SmartRoutingSettings.custom("Block", SmartRoutingRuleType.CUSTOM_DOMAIN,
            SmartRoutingRuleAction.BLOCK, listOf("blocked.example")),
        SmartRoutingSettings.custom("Direct", SmartRoutingRuleType.CUSTOM_DOMAIN,
            SmartRoutingRuleAction.DIRECT, listOf("direct.example")),
        SmartRoutingSettings.custom("Proxy", SmartRoutingRuleType.CUSTOM_DOMAIN,
            SmartRoutingRuleAction.PROXY, listOf("proxy.example")),
        SmartRoutingSettings.custom("IP", SmartRoutingRuleType.CUSTOM_IP,
            SmartRoutingRuleAction.DIRECT, listOf("203.0.113.8/32"))
    ))

    private fun settings(local: ProxyMode, lan: ProxyMode, enabled: Boolean = true) =
        VpnRuntimeSettings(local, IPv6RoutingMode.DISABLED, 0, 0, ProtocolCoreSettings(),
            lanInbound = LanInboundSettings(enabled = enabled, password = "secret", proxyMode = lan),
            smartRoutingSettings = routing)

    private fun singBox(settings: VpnRuntimeSettings): JsonObject = JsonParser.parseString(
        SingBoxConfigGenerator().generateConfig(
            listOf(node), node.id, settings.proxyMode,
            dnsSettings = settings.dnsSettings,
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800),
            lanInbound = settings.lanInbound,
            smartRoutingSettings = settings.smartRoutingSettings
        )
    ).asJsonObject

    private fun xray(settings: VpnRuntimeSettings): JsonObject =
        JsonParser.parseString(XrayVpnConfig.generate(CoreRequest(node, 20800, settings))).asJsonObject

    @Test
    fun singBoxAppliesTheSelectedProfileToTheMatchingInbounds() {
        ProxyMode.entries.forEach { local ->
            ProxyMode.entries.forEach { lan ->
                val config = singBox(settings(local, lan))
                val expected = expectedProfileInbounds(local, lan)
                val route = config.getAsJsonObject("route")
                val rules = route.getAsJsonArray("rules").map { it.asJsonObject }
                val scopedRules = rules.filter {
                    it.has("rule_set") || it.hasValue("domain_suffix", "blocked.example") ||
                        it.hasValue("domain_suffix", "direct.example") ||
                        it.hasValue("domain_suffix", "proxy.example") ||
                        it.hasValue("ip_cidr", "203.0.113.8/32")
                }
                assertEquals(4, scopedRules.size)
                scopedRules.forEach { assertEquals(expected, it.values("inbound")) }
                assertEquals("proxy", route.get("final").asString)
                val dnsRuleSets = if (local == ProxyMode.SMART || lan == ProxyMode.SMART) listOf("geosite-cn") else emptyList()
                assertEquals(dnsRuleSets, route.ruleSetTags())
                assertFalse(rules.any { it.hasValue("domain_suffix", "unused.example") || it.hasValue("ip_cidr", "192.0.2.1/32") })

                val dnsRules = config.getAsJsonObject("dns").getAsJsonArray("rules")
                    .map { it.asJsonObject }
                                        .filter { it.has("rule_set") }
                assertEquals(dnsRuleSets, dnsRules.flatMap { it.values("rule_set") })
                export("singbox", local, lan, config)
            }
        }
    }

    @Test
    fun xrayAppliesTheSelectedProfileToTheMatchingInbounds() {
        ProxyMode.entries.forEach { local ->
            ProxyMode.entries.forEach { lan ->
                val config = xray(settings(local, lan))
                val expected = expectedProfileInbounds(local, lan)
                val rules = config.getAsJsonObject("routing").getAsJsonArray("rules")
                    .map { it.asJsonObject }
                val scopedRules = rules.filter {
                    it.hasValue("domain", "domain:blocked.example") ||
                        it.hasValue("domain", "domain:direct.example") ||
                        it.hasValue("domain", "domain:proxy.example") ||
                        it.hasValue("ip", "203.0.113.8/32")
                }
                assertEquals(4, scopedRules.size)
                scopedRules.forEach { assertEquals(expected, it.values("inboundTag")) }
                assertFalse(rules.any { it.hasValue("domain", "domain:unused.example") || it.hasValue("ip", "192.0.2.1/32") })
                assertEquals("proxy", config.getAsJsonArray("outbounds")[0].asJsonObject.get("tag").asString)
                export("xray", local, lan, config)
            }
        }
    }

    @Test
    fun disabledLanKeepsCustomRulesScopedToThePhone() {
        val settings = settings(ProxyMode.GLOBAL, ProxyMode.SMART, enabled = false)
        val singBox = singBox(settings)
        assertEquals(1, singBox.getAsJsonArray("inbounds").size())
        assertFalse(singBox.getAsJsonObject("route").has("rule_set"))
        val singRule = singBox.getAsJsonObject("route").getAsJsonArray("rules")
            .map { it.asJsonObject }.single { it.hasValue("domain_suffix", "blocked.example") }
        assertEquals(listOf("internal-socks-in"), singRule.values("inbound"))

        val xray = xray(settings)
        assertEquals(1, xray.getAsJsonArray("inbounds").size())
        val xrayRule = xray.getAsJsonObject("routing").getAsJsonArray("rules")
            .map { it.asJsonObject }.single { it.hasValue("domain", "domain:blocked.example") }
        assertEquals(listOf("internal-socks-in"), xrayRule.values("inboundTag"))
    }

    @Test
    fun eachCoreGeneratesSmartModeWithAnEmptyRuleProfile() {
        val settings = settings(ProxyMode.SMART, ProxyMode.SMART).copy(smartRoutingSettings = SmartRoutingSettings())
        assertEquals(listOf("geosite-cn"), singBox(settings).getAsJsonObject("route").ruleSetTags())
        assertFalse(xray(settings).toString().contains("geosite:"))
    }

    private fun expectedProfileInbounds(local: ProxyMode, lan: ProxyMode) = buildList {
        add("internal-socks-in")
        if (lan == local) add("lan-socks-in")
    }

    private fun JsonObject.ruleSetTags(): List<String> =
        getAsJsonArray("rule_set")?.map { it.asJsonObject.get("tag").asString }.orEmpty()

    private fun JsonObject.values(key: String) = getAsJsonArray(key)?.map { it.asString }.orEmpty()
    private fun JsonObject.hasValue(key: String, value: String) = value in values(key)

    private fun export(core: String, local: ProxyMode, lan: ProxyMode, config: JsonObject) {
        val directory = File("build/inbound-routing-fixtures").apply { mkdirs() }
        File(directory, "$core-${local.name}-${lan.name}.json").writeText(config.toString())
    }
}
