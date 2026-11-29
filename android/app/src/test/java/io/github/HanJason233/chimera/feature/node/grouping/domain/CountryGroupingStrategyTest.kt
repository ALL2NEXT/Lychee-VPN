package io.github.HanJason233.chimera.feature.node.grouping.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.NodeType
import io.github.HanJason233.chimera.feature.node.grouping.model.CountryOption

class CountryGroupingStrategyTest {
    @Test
    fun `地区选项会跨订阅组合并统计节点数且忽略未知地区`() {
        val nodes = listOf(
            node("jp-a", "日本 01", sourceId = "a"),
            node("us", "美国 01", sourceId = "a"),
            node("jp-b", "🇯🇵 日本 02", sourceId = "b"),
            node("unknown", "高速节点", sourceId = "b")
        )

        val optionsByCode = CountryGroupingStrategy.groups(nodes).associateBy(CountryOption::code)

        assertEquals(setOf("JP", "US"), optionsByCode.keys)
        assertEquals(2, optionsByCode.getValue("JP").nodeCount)
        assertEquals(1, optionsByCode.getValue("US").nodeCount)
    }

    @Test
    fun `地区选项固定按靠近中国的顺序排列`() {
        val options = CountryGroupingStrategy.groups(
            listOf(
                node("us", "美国"),
                node("sg", "新加坡"),
                node("jp", "日本"),
                node("hk", "香港"),
                node("de", "德国")
            )
        )

        assertEquals(listOf("HK", "JP", "SG", "DE", "US"), options.map(CountryOption::code))
    }

    private fun node(
        id: String,
        name: String,
        sourceId: String = "source"
    ) = Node(
        id = id,
        name = name,
        type = NodeType.VLESS,
        server = "example.com",
        port = 443,
        rawLink = "vless://$id@example.com:443",
        subscriptionSourceId = sourceId
    )
}
