package io.github.HanJason233.chimera.core.engine

import io.github.HanJason233.chimera.core.network.socks.LocalSocksEndpoint

import android.app.Application
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.HanJason233.chimera.core.engine.singbox.SingBoxConfigGenerator
import io.github.HanJason233.chimera.core.engine.xray.XrayVpnConfig
import io.github.HanJason233.chimera.shared.model.IpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.ProtocolCoreSettings
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.shared.model.ProxyMode
import io.github.HanJason233.chimera.shared.model.SmartRoutingRuleAction
import io.github.HanJason233.chimera.shared.model.SmartRoutingRuleType
import io.github.HanJason233.chimera.shared.model.SmartRoutingSettings
import io.github.HanJason233.chimera.shared.model.VpnInboundMode
import io.github.HanJason233.chimera.shared.model.VpnInboundSettings
import io.github.HanJason233.chimera.core.engine.VpnRuntimeSettings
import io.github.HanJason233.chimera.feature.subscription.SubscriptionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class CoreTunConfigTest {
    private val parser = SubscriptionParser()
    private val primary = requireNotNull(parser.parseNodeLink("socks5://proxy.example:1080#Primary"))
    private val backup = requireNotNull(parser.parseNodeLink("socks5://backup.example:1080#Backup"))
    private val settings = VpnRuntimeSettings(
        proxyMode = ProxyMode.SMART,
        ipFamilySettings = IpFamilyRoutingSettings(ipv6Enabled = true),
        hysteriaUpMbps = 0,
        hysteriaDownMbps = 0,
        protocolCoreSettings = ProtocolCoreSettings(),
        smartRoutingSettings = SmartRoutingSettings(rules = listOf(
            SmartRoutingSettings.custom(
                "Blocked domains",
                SmartRoutingRuleType.CUSTOM_DOMAIN,
                SmartRoutingRuleAction.BLOCK,
                listOf("blocked.example")
            )
        ))
    )

    @Test
    fun singBoxUsesTheSelectedStackAndExistingRouting() {
        val stacks = listOf(
            VpnInboundMode.SING_BOX_GVISOR to "gvisor",
            VpnInboundMode.SING_BOX_SYSTEM to "system",
            VpnInboundMode.SING_BOX_MIXED to "mixed"
        )
        stacks.forEach { (mode, stack) ->
            val runtime = settings.copy(vpnInboundSettings = VpnInboundSettings(singBox = mode))
            val request = CoreRequest(primary, 20800, runtime)
            val tunnel = requireNotNull(request.coreTun(ProxyCore.SING_BOX))
            val config = SingBoxConfigGenerator().generateConfig(
                nodes = listOf(primary),
                selectedNodeId = primary.id,
                proxyMode = runtime.proxyMode,
                ipFamilySettings = runtime.ipFamilySettings,
                internalSocksEndpoint = request.endpoint,
                smartRoutingSettings = runtime.smartRoutingSettings,
                ruleSetDirectory = File("src/main/assets/rule-sets"),
                coreTun = tunnel,
                coreTunStack = request.inboundMode(ProxyCore.SING_BOX).singBoxStack
            )
            val json = JsonParser.parseString(config).asJsonObject
            val inbounds = json.getAsJsonArray("inbounds").map { it.asJsonObject }
            val tun = inbounds.single { it.get("type").asString == "tun" }
            assertEquals(stack, tun.get("stack").asString)
            assertEquals(tunnel.addresses.map { it.cidr }, tun.values("address"))
            assertEquals(tunnel.mtu, tun.get("mtu").asInt)
            assertFalse(tun.get("auto_route").asBoolean)
            assertTrue(inbounds.any { it.get("tag").asString == "internal-socks-in" })
            val rules = json.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
            assertTrue(rules.any {
                CORE_TUN_INBOUND_TAG in it.values("inbound") && "blocked.example" in it.values("domain_suffix")
            })
            val dnsRules = json.getAsJsonObject("dns").getAsJsonArray("rules").map { it.asJsonObject }
            assertTrue(dnsRules.any { CORE_TUN_INBOUND_TAG in it.values("inbound") })
            export("sing-box-$stack", config)
        }
    }

    @Test
    fun xrayTunUsesDnsAndFailoverWithSeparateProbeInbounds() {
        val runtime = settings.copy(vpnInboundSettings = VpnInboundSettings(xray = VpnInboundMode.XRAY_TUN))
        val request = CoreRequest(
            node = primary,
            endpoint = LocalSocksEndpoint.unauthenticated(20800),
            settings = runtime,
            outboundNodes = listOf(primary, backup),
            failoverProbeEndpoints = mapOf(
                primary.id to LocalSocksEndpoint.unauthenticated(20801),
                backup.id to LocalSocksEndpoint.unauthenticated(20802)
            )
        )
        assertNull(request.coreTun(ProxyCore.SING_BOX))
        val config = XrayVpnConfig.generate(request)
        val json = JsonParser.parseString(config).asJsonObject
        val tun = json.getAsJsonArray("inbounds").map { it.asJsonObject }
            .single { it.get("protocol").asString == "tun" }
        assertFalse(tun.has("port"))
        assertEquals(requireNotNull(request.coreTun(ProxyCore.XRAY)).mtu, tun.getAsJsonObject("settings").get("mtu").asInt)
        assertTrue("fakedns" in tun.getAsJsonObject("sniffing").values("destOverride"))
        assertTrue(json.getAsJsonObject("policy").getAsJsonObject("system").get("statsInboundUplink").asBoolean)
        val rules = json.getAsJsonObject("routing").getAsJsonArray("rules").map { it.asJsonObject }
        val dns = rules.single { it.get("outboundTag")?.asString == "dns-out" }
        assertEquals(listOf("internal-socks-in", CORE_TUN_INBOUND_TAG), dns.values("inboundTag"))
        assertTrue(rules.any {
            it.get("balancerTag")?.asString == "chimera-failover" &&
                it.values("inboundTag") == listOf("internal-socks-in", CORE_TUN_INBOUND_TAG)
        })
        export("xray", config)
    }

    @Test
    fun xrayKeepsSocksInboundWhenOnlySingBoxUsesTun() {
        val singBoxOnly = settings.copy(
            vpnInboundSettings = VpnInboundSettings(singBox = VpnInboundMode.SING_BOX_MIXED)
        )
        val requests = listOf(CoreRequest(primary, 20800), CoreRequest(primary, 20800, singBoxOnly))
        requests.forEach { request ->
            assertNull(request.coreTun(ProxyCore.XRAY))
            val json = JsonParser.parseString(XrayVpnConfig.generate(request)).asJsonObject
            assertEquals("socks", json.getAsJsonArray("inbounds").single().asJsonObject.get("protocol").asString)
        }
    }

    private fun JsonObject.values(name: String) = getAsJsonArray(name)?.map { it.asString }.orEmpty()

    private fun export(name: String, config: String) {
        val directory = File("build/core-tun-config-fixtures").apply { mkdirs() }
        File(directory, "$name.json").writeText(config)
    }
}
