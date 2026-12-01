package io.github.all2next.vpn.modules.node.grouping.domain



import io.github.all2next.vpn.shared.model.Node

/** Applies the region filter configured on the warehouse-source page. */
internal object WarehouseGroupingCountryResolver {
    fun filter(nodes: List<Node>, selectedCountryCodes: Set<String>?): List<Node> {
        if (selectedCountryCodes == null) return nodes
        return nodes.filter { it.getCountryCode() in selectedCountryCodes }
    }
}
