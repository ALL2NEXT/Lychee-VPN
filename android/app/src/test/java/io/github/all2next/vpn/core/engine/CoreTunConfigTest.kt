package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.PolicyPool
import android.app.Application
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val settings = VpnRuntimeSettings(
        proxyMode = ProxyMode.SMART,
        ipFamilySettings = IpFamilyRoutingSettings(ipv6Enabled = true),
        hysteriaUpMbps = 0,
        hysteriaDownMbps = 0,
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
    fun singBoxUsesNativeSingTunAndExistingRouting() {
        val runtime = settings.copy(vpnInboundSettings = VpnInboundSettings(VpnInboundMode.SING_TUN))
        val request = CoreRequest(primary, 20800, runtime)
        val tunnel = requireNotNull(request.coreTun())
        val config = SingBoxConfigGenerator().generateConfig(
            PolicyPool.single(primary),
            proxyMode = runtime.proxyMode,
            ipFamilySettings = runtime.ipFamilySettings,
            internalSocksEndpoint = request.endpoint,
            smartRoutingSettings = runtime.smartRoutingSettings,
            ruleSetDirectory = File("src/main/assets/rule-sets"),
            coreTun = tunnel
        )
        val json = JsonParser.parseString(config).asJsonObject
        val inbounds = json.getAsJsonArray("inbounds").map { it.asJsonObject }
        val tun = inbounds.single { it.get("type").asString == "tun" }
        assertFalse(tun.has("stack"))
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
        export("sing-tun", config)
    }

    private fun JsonObject.values(name: String) = getAsJsonArray(name)?.map { it.asString }.orEmpty()

    private fun export(name: String, config: String) {
        val directory = File("build/core-tun-config-fixtures").apply { mkdirs() }
        File(directory, "$name.json").writeText(config)
    }
}
