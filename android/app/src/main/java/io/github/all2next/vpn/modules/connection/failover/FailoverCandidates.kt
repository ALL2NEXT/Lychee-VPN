package io.github.all2next.vpn.modules.connection.failover

import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.shared.model.FailoverTransferStrategy
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType

internal suspend fun resolveFailoverCandidates(
    inventory: ConnectionNodeInventory,
    strategy: FailoverTransferStrategy?,
    primaryNodeId: String
): List<Node> {
    if (strategy == null) return emptyList()
    val candidates = when (strategy) {
        is FailoverTransferStrategy.SpecifiedNode ->
            listOfNotNull(inventory.findById(strategy.nodeId))
        is FailoverTransferStrategy.SpecifiedGroup ->
            NodeGroupKey.parse(strategy.groupId)?.let { inventory.nodesInGroup(it) }.orEmpty()
        FailoverTransferStrategy.SecondBestTestResult -> {
            val rankedNodes = inventory.allNodes()
                .filter {
                    it.urlTestLatency > 0 && it.type != NodeType.UNKNOWN && it.server.isNotBlank() &&
                        it.port in 1..65_535
                }
                .sortedWith(
                    compareBy<Node> { it.urlTestLatency }
                        .thenBy { it.sortOrder }
                        .thenBy { it.id }
                )
            val runnerUp = rankedNodes.getOrNull(1)
            val selected = if (runnerUp?.id == primaryNodeId) {
                // 当前线路本身排第二时顺延到下一条可用线路，避免故障后选回当前线路。
                rankedNodes.drop(2).firstOrNull { it.id != primaryNodeId }
            } else {
                runnerUp
            }
            listOfNotNull(selected)
        }
    }
    return candidates.distinctBy(Node::id).filter {
        it.type != NodeType.UNKNOWN && it.server.isNotBlank() && it.port in 1..65_535
    }
}
