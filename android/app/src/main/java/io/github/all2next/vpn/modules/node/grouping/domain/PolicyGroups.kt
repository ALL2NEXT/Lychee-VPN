package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.*
import io.github.all2next.vpn.shared.util.CountryCodeResolver

private fun countryTitle(code: String) = when (code) {
    "CN" -> "中国大陆"
    "TW" -> "中国台湾"
    "HK" -> "中国香港"
    "MO" -> "中国澳门"
    Node.UNKNOWN_COUNTRY -> "未知地区"
    else -> CountryCodeResolver.displayName(code) ?: code
}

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
        val auto = group(GLOBAL_AUTO, "全球自动选择", nodes.keys.toList(), true)
        root += group(GLOBAL_MANUAL, "全球", listOf(auto) + nodes.keys)
        val byCountry = nodes.values.groupBy({ it.getCountryCode() ?: Node.UNKNOWN_COUNTRY }, Node::outboundTag)
        val titles = byCountry.keys.associateWith(::countryTitle)
        val codes = byCountry.keys.sortedWith(compareBy({ it == Node.UNKNOWN_COUNTRY }, { titles[it] }, { it }))
        for (code in codes) {
            val tags = byCountry.getValue(code)
            val name = titles.getValue(code)
            val key = countrySelector(code)
            val auto = group("$key-auto", "${name}自动选择", tags, true)
            root += group(key, name, listOf(auto) + tags)
        }
    }
    if (standalone != null && standalone.outboundTag !in nodes) {
        nodes[standalone.outboundTag] = standalone
        root += standalone.outboundTag
    }
    group(GLOBAL_SELECTOR, "GLOBAL", root)
    return PolicyPool(nodes, groups)
}
