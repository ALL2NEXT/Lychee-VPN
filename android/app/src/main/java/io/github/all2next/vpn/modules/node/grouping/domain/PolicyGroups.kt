package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.modules.node.api.CountryContinent
import io.github.all2next.vpn.modules.node.api.CountryGroupingStrategy
import io.github.all2next.vpn.shared.model.*

/** Input is the compatible, source-filtered inventory. An explicit warehouse pick may be outside it. */
internal fun buildPolicyPool(eligible: List<Node>, standalone: Node? = null): PolicyPool {
    val nodes = eligible.distinctBy(Node::id).sortedBy(Node::id).associateBy(Node::outboundTag).toMutableMap()
    if (nodes.isEmpty() && standalone == null) return PolicyPool.EMPTY
    val groups = linkedMapOf<String, PolicyGroup>()
    fun group(tag: String, title: String, members: List<String>, auto: Boolean = false): String {
        check(groups.put(tag, PolicyGroup(tag, title, members, auto)) == null)
        return tag
    }
    val root = mutableListOf<String>()
    if (nodes.isNotEmpty()) {
        root += group(GLOBAL_AUTO, "全局自动选择", nodes.keys.toList(), true)
        root += group(GLOBAL_MANUAL, "全局手动选择", nodes.keys.toList())
        val countries = CountryGroupingStrategy.groups(nodes.values.toList())
        val codes = countries.mapTo(mutableSetOf()) { it.code }
        val byCountry = nodes.values.groupBy { it.getCountryCode()?.takeIf(codes::contains) ?: Node.UNKNOWN_COUNTRY }
        val regions = countries.groupBy { it.continent }.toMutableMap()
        if (Node.UNKNOWN_COUNTRY in byCountry) regions.putIfAbsent(CountryContinent.UNKNOWN, emptyList())
        for ((continent, entries) in regions) {
            val title = if (continent == CountryContinent.UNKNOWN) "其他地区" else continent.title
            val id = "policy-continent-${continent.name}"
            val children = mutableListOf<String>()
            val members = mutableListOf<String>()
            val names = if (continent == CountryContinent.UNKNOWN) mapOf(Node.UNKNOWN_COUNTRY to "未知地区")
                else entries.associate { it.code to it.name }
            for ((code, name) in names.toSortedMap()) {
                val tags = byCountry.getValue(code).map(Node::outboundTag)
                val key = "policy-country-$code"
                val auto = group("$key-auto", "${name}自动选择", tags, true)
                children += group(key, name, listOf(auto) + tags)
                members += tags
            }
            val auto = group("$id-auto", "${title}自动选择", members, true)
            root += group(id, title, listOf(auto) + children)
        }
    }
    if (standalone != null && standalone.outboundTag !in nodes) {
        nodes[standalone.outboundTag] = standalone
        root += standalone.outboundTag
    }
    group(GLOBAL_SELECTOR, "GLOBAL", root)
    return PolicyPool(nodes, groups)
}
