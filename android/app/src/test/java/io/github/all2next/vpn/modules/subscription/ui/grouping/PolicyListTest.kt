package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.*
import org.junit.Assert.*
import org.junit.Test

class PolicyListTest {
    private fun node(id: String, country: String?) = Node(
        id, "线路 $id", NodeType.SOCKS, "example.org", 1080, "socks://example.org:1080",
        country = country, subscriptionSourceName = "Source $id"
    )

    private val tokyo = node("1", "JP")
    private val osaka = node("2", "JP")
    private val pool = buildPolicyPool(listOf(tokyo, osaka, node("3", "HK"), node("4", "DE"), node("5", null)))
    private val japan = "policy-country-JP"

    @Test fun flatListIncludesCountryAutomaticChoiceAndNodesExactlyOncePerCountry() {
        val groups = pool.listGroups("")
        val tags = groups.map { it.tag }
        assertEquals(listOf(GLOBAL_MANUAL,
            "policy-country-HK", "policy-country-DE", japan, "policy-country-ZZ"), tags)
        val global = groups.first()
        assertEquals("全球", global.title)
        assertEquals(listOf(GLOBAL_AUTO) + pool.nodes.keys, global.members)
        assertEquals(listOf("$japan-auto", tokyo.outboundTag, osaka.outboundTag),
            groups.single { it.tag == japan }.members)
        assertEquals(2, groups.count { tokyo.outboundTag in it.members })
        assertEquals(listOf("全球", "中国香港", "德国", "日本", "未知地区"), groups.map { it.title })
        assertTrue(PolicyPool.EMPTY.listGroups("").isEmpty())
        assertTrue(buildPolicyPool(emptyList(), tokyo).listGroups("").isEmpty())
    }

    @Test fun searchFindsBothTypesAndRestrictsTestsToMatchingMembers() {
        val codes = pool.listGroups(" jp ").map { it.tag }
        assertEquals(listOf(japan), codes)
        val auto = pool.listGroups("日本自动选择").single()
        assertEquals(japan, auto.tag)
        assertEquals(listOf("$japan-auto"), auto.members)
        assertEquals(listOf(tokyo, osaka), pool.testTargets(auto.members, emptyMap()))
        val globalAuto = pool.listGroups("全球自动选择").single()
        assertEquals(GLOBAL_MANUAL, globalAuto.tag)
        assertEquals(listOf(GLOBAL_AUTO), globalAuto.members)
        assertEquals(pool.nodes.values.toList(), pool.testTargets(globalAuto.members, emptyMap()))
        val matches = pool.listGroups("source 2")
        assertEquals(pool.listGroups("线路 2"), matches)
        assertEquals(2, matches.size)
        assertTrue(matches.all { it.members == listOf(osaka.outboundTag) })
        assertEquals(listOf(osaka), pool.testTargets(matches.flatMap { it.members }, emptyMap()))
        assertTrue(pool.listGroups("selector").isEmpty())
        assertTrue(pool.listGroups("urltest").isEmpty())
        assertTrue(pool.listGroups("nothing").isEmpty())
    }

    @Test fun everyCardSelectsTheCompletePathChildFirst() {
        for (group in pool.listGroups("")) {
            for (member in group.members) {
                val path = pool.path(group.tag, member)
                assertEquals(GLOBAL_SELECTOR, path.keys.last())
                assertTrue(member in path.values)
                assertEquals(path, pool.selection(PolicyTarget(path = path)))
                val offline = pool.listChoices(PolicySettings(saved = path), null)
                if (member in pool.nodes) assertEquals(pool.nodes[member], pool.selectedNode(GLOBAL_SELECTOR, offline))
            }
        }
        val auto = mapOf(japan to "$japan-auto", GLOBAL_SELECTOR to japan)
        assertEquals(auto, pool.path(GLOBAL_SELECTOR, japan))
        assertEquals(auto, pool.path(japan, "$japan-auto"))
        assertEquals(mapOf(japan to osaka.outboundTag, GLOBAL_SELECTOR to japan), pool.path(japan, osaka.outboundTag))
        val globalAuto = mapOf(GLOBAL_MANUAL to GLOBAL_AUTO, GLOBAL_SELECTOR to GLOBAL_MANUAL)
        assertEquals(globalAuto, pool.path(GLOBAL_SELECTOR, GLOBAL_MANUAL))
        assertEquals(globalAuto, pool.path(GLOBAL_MANUAL, GLOBAL_AUTO))
        val globalNode = mapOf(GLOBAL_MANUAL to osaka.outboundTag, GLOBAL_SELECTOR to GLOBAL_MANUAL)
        assertEquals(globalNode, pool.path(GLOBAL_MANUAL, osaka.outboundTag))
        assertThrows(IllegalArgumentException::class.java) { pool.path(GLOBAL_AUTO, osaka.outboundTag) }
    }

    @Test fun liveChoicesIncludeAutomaticAndNeverFallBackToPreferences() {
        val saved = PolicySettings(saved = pool.path(japan, osaka.outboundTag))
        val offline = pool.listChoices(saved, null)
        assertFalse(GLOBAL_AUTO in offline)
        assertEquals(osaka, pool.selectedNode(GLOBAL_SELECTOR, offline))
        val live = PolicyRuntime(pool, pool.defaults(emptyMap()), mapOf(GLOBAL_AUTO to tokyo.outboundTag), emptyMap())
        val choices = pool.listChoices(saved, live)
        assertEquals(tokyo, pool.selectedNode(GLOBAL_SELECTOR, choices))
        assertEquals(
            pool.nodes.values.toList(),
            pool.testTargets(listOf(GLOBAL_AUTO, GLOBAL_MANUAL, tokyo.outboundTag), choices)
        )
        assertEquals(pool.nodes.values.toList(), pool.testTargets(listOf(GLOBAL_MANUAL), choices))
        assertTrue(pool.listChoices(saved, live.copy(reachable = false)).isEmpty())
        assertEquals(listOf(tokyo, osaka), pool.testTargets(listOf(japan), pool.defaults(emptyMap())))
    }

    @Test fun locateIncludesOnlyExpandedRowsAboveTargetAndReflows() {
        val groups = pool.listGroups("")
        val expanded = listOf(GLOBAL_MANUAL)
        val last = pool.groups.getValue(GLOBAL_MANUAL).members.last()
        assertEquals(3, groups.itemIndex(GLOBAL_MANUAL, last, expanded, 2))
        assertEquals(2, groups.itemIndex(GLOBAL_MANUAL, last, expanded, 3))
        assertEquals(0, groups.itemIndex(GLOBAL_MANUAL, last, emptyList(), 2))
        val japanLast = pool.groups.getValue(japan).members.last()
        assertEquals(8, groups.itemIndex(japan, japanLast, expanded + japan, 2))
        assertEquals(6, groups.itemIndex(japan, japanLast, expanded + japan, 3))
        assertNull(groups.itemIndex("missing", null, expanded, 2))
        assertEquals(2, policyColumns(328f, 1f))
        assertEquals(3, policyColumns(660f, 1f))
        assertEquals(1, policyColumns(320f, 1.6f))
    }
}
