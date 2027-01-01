package io.github.all2next.vpn.modules.subscription.api

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource

data class NodeGroupingDetailRequest(
    val groupKey: NodeGroupKey,
    val groupName: String,
    val nodeId: String?
) {
    companion object {
        fun forCurrentNode(
            group: NodeGroupKey?, name: String, node: Node?, countryNodes: List<Node>
        ): NodeGroupingDetailRequest? {
            // 切换策略后，当前线路仍可能属于原来的源。
            val sourceId = node?.subscriptionSourceId?.takeIf { it.isNotBlank() }
            if (node != null && sourceId != null) {
                val inRegion = group is NodeGroupKey.Region && countryNodes.any {
                    it.id == node.id && it.getCountryCode() == group.regionCode
                }
                val source = when (node.source) {
                    NodeSource.SUBSCRIPTION -> NodeGroupKey.Subscription(sourceId)
                    NodeSource.LOCAL_GROUP -> NodeGroupKey.Imported(sourceId)
                }
                if (!inRegion && group != source) {
                    return NodeGroupingDetailRequest(source, node.getConnectionGroupName(), node.id)
                }
            }
            return group?.let { NodeGroupingDetailRequest(it, name, node?.id) }
        }
    }
}
