package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.node.grouping.domain.buildRegionGroups
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionGroupListTest {
    private fun node(id: String, country: String?) = Node(
        id, "线路 $id", NodeType.SOCKS, "example.org", 1080,
        "socks://example.org:1080", country = country,
        subscriptionSourceName = "Source $id"
    )

    private val tokyo = node("1", "JP")
    private val osaka = node("2", "JP")
    private val groups = buildRegionGroups(
        listOf(tokyo, osaka, node("3", "HK"), node("4", "DE"), node("5", null))
    )
    private val global = NodeGroupKey.Region(GLOBAL_REGION_CODE).value
    private val japan = NodeGroupKey.Region("JP").value

    @Test fun regionGroupsReferenceNodesDirectlyWithoutNestedAutomaticGroups() {
        assertEquals(
            listOf("全球", "中国香港", "德国", "日本", "未知地区"),
            groups.map { it.name }
        )
        assertEquals(5, groups.first().nodes.size)
        assertEquals(listOf(tokyo, osaka), groups.single { it.key == NodeGroupKey.Region("JP") }.nodes)
        assertEquals(2, groups.count { tokyo in it.nodes })
        assertTrue(groups.all { group ->
            group.nodes.all { node -> group.nodes.count { it.id == node.id } == 1 }
        })
        assertTrue(buildRegionGroups(emptyList()).isEmpty())
    }

    @Test fun searchMatchesRegionsCodesNodesAndSourcesWithoutDuplicatingRows() {
        assertEquals(listOf(japan), groups.filterFor(" jp ").map { it.key.value })
        assertEquals(listOf(japan), groups.filterFor("日本").map { it.key.value })
        val sourceMatches = groups.filterFor("source 2")
        assertEquals(listOf(global, japan), sourceMatches.map { it.key.value })
        assertTrue(sourceMatches.all { it.nodes == listOf(osaka) })
        assertTrue(groups.filterFor("nothing").isEmpty())
    }

    @Test fun expandedListIndexAccountsOnlyForDirectNodeRows() {
        val expanded = listOf(global)
        val lastGlobal = groups.first().nodes.last()
        assertEquals(3, groups.itemIndex(global, lastGlobal.id, expanded, 2))
        assertEquals(2, groups.itemIndex(global, lastGlobal.id, expanded, 3))
        assertEquals(0, groups.itemIndex(global, lastGlobal.id, emptyList(), 2))
        val expandedJapan = expanded + japan
        assertEquals(7, groups.itemIndex(japan, osaka.id, expandedJapan, 2))
        assertEquals(6, groups.itemIndex(japan, osaka.id, expandedJapan, 3))
        assertNull(groups.itemIndex("missing", null, expandedJapan, 2))
        assertEquals(2, connectionColumns(328f, 1f))
        assertEquals(3, connectionColumns(660f, 1f))
        assertEquals(1, connectionColumns(320f, 1.6f))
    }
}
