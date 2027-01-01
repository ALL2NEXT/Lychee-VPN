package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.util.CountryCodeResolver

internal fun regionGroupName(code: String): String = when (code) {
    GLOBAL_REGION_CODE -> "全球"
    "CN" -> "中国大陆"
    "TW" -> "中国台湾"
    "HK" -> "中国香港"
    "MO" -> "中国澳门"
    Node.UNKNOWN_COUNTRY -> "未知地区"
    else -> CountryCodeResolver.displayName(code) ?: code
}

/**
 * Builds second-level region groups as references into the source-filtered
 * primary inventory. No node data is copied and no nested groups are created.
 */
internal fun buildRegionGroups(nodes: List<Node>): List<ConnectionGroup> {
    val unique = nodes.distinctBy(Node::id)
    if (unique.isEmpty()) return emptyList()
    val groups = mutableListOf(
        ConnectionGroup(
            key = NodeGroupKey.Region(GLOBAL_REGION_CODE),
            name = regionGroupName(GLOBAL_REGION_CODE),
            nodes = unique
        )
    )
    val byCountry = unique.groupBy { it.getCountryCode() ?: Node.UNKNOWN_COUNTRY }
    val codes = byCountry.keys.sortedWith(
        compareBy({ it == Node.UNKNOWN_COUNTRY }, { regionGroupName(it) }, { it })
    )
    codes.forEach { code ->
        groups += ConnectionGroup(
            key = NodeGroupKey.Region(code),
            name = regionGroupName(code),
            nodes = byCountry.getValue(code)
        )
    }
    return groups
}
