package io.github.all2next.vpn.core.engine

import android.app.Application
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.PROXY_SELECTOR_TAG
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import io.github.all2next.vpn.shared.model.RoutingSettings
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.outboundTag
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
class ConnectionPoolTest {
    private val group = NodeGroupKey.Region("JP")
    private val first = node("a", "JP", 20101)
    private val second = node("b", "JP", 20102)
    private val pool = ConnectionPool.fromNodes(
        group = group,
        groupName = "日本",
        nodes = listOf(first, second),
        automatic = false,
        selectedNodeId = first.id
    )

    private fun node(id: String, country: String?, port: Int): Node = Node(
        id = id,
        name = "节点 $id",
        type = NodeType.SOCKS,
        server = "127.0.0.1",
        port = port,
        rawLink = "socks5://127.0.0.1:$port#test",
        country = country,
        source = io.github.all2next.vpn.shared.model.NodeSource.LOCAL_GROUP
    )

    @Test fun selectorContainsOnlyAutoAndCurrentGroupLeafOutbounds() {
        val json = JsonParser.parseString(
            SingBoxConfigGenerator().generateConfig(
                pool,
                ProxyMode.GLOBAL,
                control = ClashEndpoint(20100, "test-secret"),
                internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20103)
            )
        ).asJsonObject
        val outbounds = json.getAsJsonArray("outbounds").map { it.asJsonObject }
        assertEquals(2, outbounds.count { it["type"].asString == "socks" })
        assertEquals(1, outbounds.count { it["type"].asString == "urltest" })
        assertEquals(1, outbounds.count { it["type"].asString == "selector" })
        val auto = outbounds.single { it["tag"].asString == AUTO_OUTBOUND_TAG }
        assertEquals(
            listOf(first.outboundTag, second.outboundTag),
            auto["outbounds"].asJsonArray.map { it.asString }
        )
        val selector = outbounds.single { it["tag"].asString == PROXY_SELECTOR_TAG }
        assertEquals(
            listOf(AUTO_OUTBOUND_TAG, first.outboundTag, second.outboundTag),
            selector["outbounds"].asJsonArray.map { it.asString }
        )
        assertEquals(first.outboundTag, selector["default"].asString)
        assertTrue(selector["interrupt_exist_connections"].asBoolean)
        assertTrue(outbounds.none { it["tag"].asString.startsWith("policy-") })
        assertEquals("proxy", json.getAsJsonObject("route")["final"].asString)
        assertEquals(
            outbounds.size,
            outbounds.map { it["tag"].asString }.distinct().size
        )
    }

    @Test fun urlTestModeIsTheSelectorDefaultAndRebuildKeepsTheEffectiveNode() {
        val automaticPool = pool.copy(automatic = true)
        val autoRuntime = ConnectionRuntime(
            pool = automaticPool,
            selectorTarget = AUTO_OUTBOUND_TAG,
            automaticExit = second.outboundTag
        )
        assertTrue(autoRuntime.automatic)
        assertEquals(second, autoRuntime.exit())
        assertEquals(
            ConnectionTarget(group = group, automatic = true, reload = true),
            autoRuntime.rebuildTarget()
        )
        val manualRuntime = autoRuntime.copy(selectorTarget = first.outboundTag)
        assertEquals(first, manualRuntime.exit())
        assertEquals(
            ConnectionTarget(group = group, nodeId = first.id, automatic = false, reload = true),
            manualRuntime.rebuildTarget()
        )
    }

    @Test fun allGroupsDefaultToUrlTestEvenAfterManualSelection() {
        val groups = listOf(
            NodeGroupKey.Subscription("official"),
            NodeGroupKey.Imported("personal"),
            NodeGroupKey.Region("JP"),
            NodeGroupKey.Region(io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE)
        )
        for (key in groups) {
            val fresh = ConnectionPool.fromNodes(key, "group", listOf(first, second))
            assertTrue(fresh.automatic)
            assertEquals(AUTO_OUTBOUND_TAG, fresh.defaultSelectorTarget)
            val manual = io.github.all2next.vpn.shared.model.ConnectionSettings(key, second.id)
            val reset = manual.withTarget(key, ConnectionTarget(group = key))
            assertTrue(reset.isAutomatic(key))
            assertEquals(null, reset.selectedNodeId)
            assertEquals(second.id, manual.withTarget(key, null).selectedNodeId)
        }
    }

    @Test fun selectorResolutionSwitchesBetweenManualAndAutomaticWithoutRestartingTheCore() {
        assertEquals(AUTO_OUTBOUND_TAG, pool.resolveSelector(ConnectionTarget(automatic = true)))
        assertEquals(second.outboundTag, pool.resolveSelector(
            ConnectionTarget(group = group, nodeId = second.id, automatic = false)
        ))
        assertEquals(AUTO_OUTBOUND_TAG, pool.resolveSelector(ConnectionTarget(group = group)))
        assertTrue(runCatching {
            pool.resolveSelector(ConnectionTarget(group = group, nodeId = "missing"))
        }.isFailure)
    }

    @Test fun legacyRoutingTargetsBecomeCurrentProxyWithoutTouchingDirectAndBlock() {
        fun rule(domain: String, outbound: String, action: RoutingRuleAction) =
            RoutingRule(domain, domain, action, domains = listOf(domain), outboundTag = outbound)
        val settings = ConnectionSettings(
            test = SpeedTestSettings(
                urlTestUrl = "http://probe.example/check",
                policyIntervalSeconds = 120,
                policyToleranceMs = 15,
                policyIdleSeconds = 300
            )
        )
        val result = SingBoxConfigGenerator().generateConfig(
            pool,
            ProxyMode.RULE,
            connection = settings,
            control = ClashEndpoint(20100, "test-secret"),
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20103),
            routingSettings = RoutingSettings(listOf(
                rule("proxy.example", "policy-country-DE", RoutingRuleAction.PROXY),
                rule("direct.example", "direct", RoutingRuleAction.DIRECT),
                rule("block.example", "block", RoutingRuleAction.BLOCK)
            ))
        )
        val json = JsonParser.parseString(result).asJsonObject
        val auto = json.getAsJsonArray("outbounds").map { it.asJsonObject }
            .single { it["tag"].asString == AUTO_OUTBOUND_TAG }
        assertEquals("120s", auto["interval"].asString)
        assertEquals(15, auto["tolerance"].asInt)
        assertEquals("300s", auto["idle_timeout"].asString)
        val routes = json.getAsJsonObject("route").getAsJsonArray("rules")
            .map { it.asJsonObject }
        val outcomes = routes.takeLast(3).map { (it["outbound"] ?: it["action"]).asString }
        assertEquals(listOf("proxy", "direct", "reject"), outcomes)
        File("build/connection-pool-fixtures/session.json").apply {
            checkNotNull(parentFile).mkdirs()
        }.writeText(result)
    }

    @Test fun poolRejectsDuplicateIdsReservedTagsAndStaleSelection() {
        assertEquals(1, ConnectionPool.fromNodes(
            group, "日本", listOf(first, first.copy(name = "duplicate"))
        ).nodes.size)
        assertTrue(runCatching {
            ConnectionPool(
                group = group,
                nodes = mapOf(AUTO_OUTBOUND_TAG to first)
            ).validate()
        }.isFailure)
        assertNull(
            ConnectionPool.fromNodes(
                group,
                "日本",
                listOf(first),
                selectedNodeId = "missing"
            ).selectedNodeId
        )
        val other = ConnectionPool.fromNodes(
            NodeGroupKey.Region(GLOBAL_REGION_CODE),
            "全球",
            listOf(first.copy(latency = 99))
        )
        assertFalse(pool.sameConfiguration(other))
        assertTrue(pool.sameConfiguration(pool.copy(nodes = pool.nodes.mapValues { (_, node) ->
            node.copy(latency = 50)
        })))
    }
}
