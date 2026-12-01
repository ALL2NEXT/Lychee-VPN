package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.modules.node.api.CountryGroupingStrategy
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.modules.node.api.CountryOption

class CountryGroupingStrategyTest {
    @Test
    fun `地区选项会跨订阅组合并统计节点数且忽略未知地区`() {
        val nodes = listOf(
            node("jp-a", "日本 01", country = "JP", sourceId = "a"),
            node("us", "美国 01", country = "US", sourceId = "a"),
            node("jp-b", "🇯🇵 日本 02", country = "JP", sourceId = "b"),
            node("unknown", "🇯🇵 高速节点", sourceId = "b")
        )

        val optionsByCode = CountryGroupingStrategy.groups(nodes).associateBy(CountryOption::code)

        assertEquals(setOf("JP", "US"), optionsByCode.keys)
        assertEquals(2, optionsByCode.getValue("JP").nodeCount)
        assertEquals(1, optionsByCode.getValue("US").nodeCount)
    }

    @Test
    fun `地区选项先按洲再按地区名称排序`() {
        val options = CountryGroupingStrategy.groups(
            listOf(
                node("us", "美国", country = "US"),
                node("sg", "新加坡", country = "SG"),
                node("jp", "日本", country = "JP"),
                node("hk", "香港", country = "HK"),
                node("de", "德国", country = "DE")
            )
        )

        val asia = setOf("HK", "JP", "SG")
        assertEquals(asia, options.take(3).map(CountryOption::code).toSet())
        assertEquals(options.take(3).map(CountryOption::name).sorted(), options.take(3).map(CountryOption::name))
        assertEquals(listOf("US", "DE"), options.drop(3).map(CountryOption::code))
    }

    private fun node(
        id: String,
        name: String,
        country: String? = null,
        sourceId: String = "source"
    ) = Node(
        id = id,
        name = name,
        type = NodeType.VLESS,
        server = "example.com",
        port = 443,
        rawLink = "vless://$id@example.com:443",
        country = country,
        subscriptionSourceId = sourceId
    )
}
