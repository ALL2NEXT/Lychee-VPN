package io.github.all2next.vpn.core.engine

import android.app.Application
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.modules.node.data.compatiblePool
import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import io.github.all2next.vpn.shared.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class PolicyPoolTest {
    private fun node(id: String, country: String?, port: Int, host: String = "127.0.0.1"): Node =
        checkNotNull(SubscriptionParser().parseNodeLink("socks5://$host:$port#test")).copy(
            id = id, country = country, subscriptionSourceId = "source", source = if (id == "a")
                NodeSource.SUBSCRIPTION else NodeSource.LOCAL_GROUP
        )
    private val jp = node("a", "JP", 20101)
    private val hk = node("b", "HK", 20102)
    private val japan = "policy-country-JP"
    private val hongKong = "policy-country-HK"

    @Test fun uniqueLeavesStableMembershipAndUnknownRegion() {
        val unknown = node("z", null, 20401)
        val pool = compatiblePool(listOf(jp, hk, jp, unknown,
            node("gone", "FR", 20301).copy(isAvailable = false), jp.copy(id = "invalid", type = NodeType.UNKNOWN)))
        pool.validate()
        assertEquals(3, pool.nodes.size)
        val nodeTags = listOf(jp.outboundTag, hk.outboundTag, unknown.outboundTag)
        assertEquals(nodeTags, pool.groups.getValue(GLOBAL_AUTO).members)
        assertEquals(listOf(GLOBAL_AUTO) + nodeTags, pool.groups.getValue(GLOBAL_MANUAL).members)
        val countries = listOf(hongKong, japan, "policy-country-ZZ")
        assertEquals(listOf(GLOBAL_MANUAL) + countries, pool.groups.getValue(GLOBAL_SELECTOR).members)
        assertFalse(GLOBAL_AUTO in pool.groups.getValue(GLOBAL_SELECTOR).members)
        assertEquals(3 + 2 * countries.size, pool.groups.size)
        for (tag in countries) {
            val auto = pool.groups.getValue("$tag-auto")
            assertTrue(auto.automatic)
            assertEquals(listOf(auto.tag) + auto.members, pool.groups.getValue(tag).members)
        }
        assertEquals(listOf(unknown.outboundTag), pool.groups.getValue("policy-country-ZZ-auto").members)
        assertFalse("policy-country-FR" in pool.groups)
        assertEquals("未知地区", pool.groups.getValue("policy-country-ZZ").title)
        assertTrue(pool.groups.values.filter { it.automatic }.all { it.members.all(pool.nodes::containsKey) })
        assertTrue(pool.sameConfiguration(buildPolicyPool(listOf(unknown, hk, jp.copy(latency = 12)))))
        assertFalse(pool.sameConfiguration(buildPolicyPool(listOf(unknown, hk, jp.copy(country = "DE")))))
        assertFalse(pool.sameConfiguration(buildPolicyPool(listOf(hk, jp))))
        val path = pool.path(japan, jp.outboundTag)
        assertEquals(listOf(japan, GLOBAL_SELECTOR), path.keys.toList())
        assertEquals(jp, PolicyRuntime(pool, path, emptyMap(), emptyMap()).exit())
        val globalAuto = pool.path(GLOBAL_SELECTOR, GLOBAL_MANUAL)
        assertEquals(listOf(GLOBAL_MANUAL to GLOBAL_AUTO, GLOBAL_SELECTOR to GLOBAL_MANUAL), globalAuto.toList())
        assertEquals(globalAuto, pool.path(GLOBAL_MANUAL, GLOBAL_AUTO))
        assertEquals(globalAuto, pool.selection(PolicyTarget(path = mapOf(GLOBAL_SELECTOR to GLOBAL_AUTO))))
        assertNull(PolicyRuntime(pool, globalAuto, emptyMap(), emptyMap()).exit())
        assertEquals(hk, PolicyRuntime(pool, globalAuto,
            mapOf(GLOBAL_AUTO to hk.outboundTag), emptyMap()).exit())
    }

    @Test fun explicitWarehousePickDoesNotEnterFilteredGroups() {
        val pool = buildPolicyPool(listOf(jp), hk)
        pool.validate()
        assertEquals(listOf(GLOBAL_AUTO, jp.outboundTag), pool.groups.getValue(GLOBAL_MANUAL).members)
        assertEquals(mapOf(GLOBAL_SELECTOR to hk.outboundTag), pool.selection(PolicyTarget(hk)))
        assertFalse(hongKong in pool.groups)
        assertTrue(runCatching { pool.selection(PolicyTarget(hk.copy(port = 9999))) }.isFailure)
        buildPolicyPool(emptyList(), hk).validate()
    }

    @Test fun countryTapResetsManualPickAndStartupKeepsUnrelatedSelections() {
        val pool = buildPolicyPool(listOf(jp, hk))
        val saved = PolicySettings(saved = pool.path(japan, jp.outboundTag) + (hongKong to hk.outboundTag))
        val auto = pool.path(GLOBAL_SELECTOR, japan)
        assertEquals(listOf(japan to "$japan-auto", GLOBAL_SELECTOR to japan), auto.toList())
        val initial = pool.initialSelectors(saved, PolicyTarget(path = auto))
        assertEquals(initial, pool.initialSelectors(PolicySettings(saved = saved.saved + auto)))
        assertEquals(hk.outboundTag, initial[hongKong])
        assertEquals(jp, PolicyRuntime(pool, initial, mapOf("$japan-auto" to jp.outboundTag), emptyMap()).exit())
        assertEquals(pool.defaults(auto), pool.initialSelectors(PolicySettings(country = "JP")))
        assertEquals(pool.defaults(pool.path(GLOBAL_MANUAL, hk.outboundTag)),
            pool.initialSelectors(PolicySettings(country = "JP", directNodeId = hk.id)))
        val rebuilt = buildPolicyPool(listOf(hk)).initialSelectors(saved)
        assertEquals(GLOBAL_MANUAL, rebuilt[GLOBAL_SELECTOR])
        assertEquals(GLOBAL_AUTO, rebuilt[GLOBAL_MANUAL])
        assertThrows(IllegalArgumentException::class.java) { pool.selection(PolicyTarget()) }
        assertThrows(IllegalArgumentException::class.java) {
            pool.selection(PolicyTarget(path = auto + ("$japan-auto" to jp.outboundTag)))
        }
        assertThrows(IllegalArgumentException::class.java) { pool.path(GLOBAL_AUTO, jp.outboundTag) }
        assertEquals(mapOf(GLOBAL_MANUAL to jp.outboundTag, GLOBAL_SELECTOR to GLOBAL_MANUAL),
            pool.selection(PolicyTarget(node = jp)))
    }

    @Test fun rejectBadReferencesAndCycles() {
        val pool = buildPolicyPool(listOf(jp))
        assertThrows(IllegalArgumentException::class.java) { PolicyPool.EMPTY.validate() }
        for (invalid in listOf(emptyList(), listOf("unknown"), listOf(GLOBAL_SELECTOR), listOf("direct"))) {
            val bad = pool.groups.getValue(japan).copy(members = invalid)
            assertThrows(IllegalArgumentException::class.java) {
                pool.copy(groups = pool.groups + (japan to bad)).validate()
            }
        }
        assertThrows(IllegalArgumentException::class.java) { pool.path(japan, hk.outboundTag) }
    }

    @Test fun allEndpointAddressesPrecedeUserRules() {
        val pool = buildPolicyPool(listOf(jp, node("v6", "US", 20303, "[2001:db8::1]"),
            node("h", "US", 20103, "one.example"), node("d", "DE", 20104, "two.example")))
        val json = JsonParser.parseString(SingBoxConfigGenerator().generateConfig(pool, ProxyMode.GLOBAL)).asJsonObject
        val dns = json.getAsJsonObject("dns").getAsJsonArray("rules")[0].asJsonObject
        assertEquals(setOf("one.example", "two.example"), dns.getAsJsonArray("domain").map { it.asString }.toSet())
        assertEquals("dns-direct", dns["server"].asString)
        val rules = json.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
        val addresses = rules.single { it.has("ip_cidr") }.getAsJsonArray("ip_cidr").map { it.asString }
        assertTrue(addresses.any { it.endsWith("/128") })
        assertTrue("127.0.0.1/32" in addresses)
    }

    @Test fun exportNativeTwoExitSession() {
        val pool = buildPolicyPool(listOf(jp, hk))
        fun rule(domain: String, group: String) = SmartRoutingRule(
            domain, domain, SmartRoutingRuleType.CUSTOM_DOMAIN, SmartRoutingRuleAction.GROUP,
            values = listOf(domain), outboundTag = group
        )
        val settings = PolicySettings(
            saved = pool.path(japan, jp.outboundTag),
            test = SpeedTestSettings(urlTestUrl = "http://probe.example/check", policyIntervalSeconds = 120,
                policyToleranceMs = 15, policyIdleSeconds = 300)
        )
        val result = SingBoxConfigGenerator().generateConfig(
            pool, ProxyMode.GLOBAL, policy = settings, control = ClashEndpoint(20100, "test-secret"),
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20103),
            smartRoutingSettings = SmartRoutingSettings(listOf(rule("jp.example", japan),
                rule("hk.example", hongKong), rule("missing.example", "policy-gone")))
        )
        val json = JsonParser.parseString(result).asJsonObject
        val out = json.getAsJsonArray("outbounds").map { it.asJsonObject }
        assertEquals(2, out.count { it["type"].asString == "socks" })
        assertEquals(4, out.count { it["type"].asString == "selector" })
        assertEquals(3, out.count { it["type"].asString == "urltest" })
        assertEquals(japan, out.single { it["tag"].asString == GLOBAL_SELECTOR }["default"].asString)
        assertEquals(
            listOf(GLOBAL_MANUAL, hongKong, japan),
            out.single { it["tag"].asString == GLOBAL_SELECTOR }["outbounds"].asJsonArray.map { it.asString }
        )
        assertEquals(
            listOf(GLOBAL_AUTO, jp.outboundTag, hk.outboundTag),
            out.single { it["tag"].asString == GLOBAL_MANUAL }["outbounds"].asJsonArray.map { it.asString }
        )
        assertEquals(jp.outboundTag, out.single { it["tag"].asString == japan }["default"].asString)
        assertEquals(out.size, out.distinctBy { it["tag"].asString }.size)
        val auto = out.single { it["tag"].asString == GLOBAL_AUTO }
        assertEquals(listOf(jp.outboundTag, hk.outboundTag), auto["outbounds"].asJsonArray.map { it.asString })
        assertEquals("120s", auto["interval"].asString)
        assertEquals(15, auto["tolerance"].asInt)
        assertEquals("300s", auto["idle_timeout"].asString)
        val routes = json.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
        assertEquals(listOf(japan, hongKong, "reject"), routes.takeLast(3).map { (it["outbound"] ?: it["action"]).asString })
        File("build/policy-fixtures/session.json").apply { checkNotNull(parentFile).mkdirs() }.writeText(result)
    }
}
