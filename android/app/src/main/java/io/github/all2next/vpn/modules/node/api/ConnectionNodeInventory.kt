package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey

internal interface ConnectionNodeInventory {
    suspend fun findNode(raw: String, name: String): Node
    suspend fun findById(id: String): Node?
    suspend fun allNodes(): List<Node>
    suspend fun nodesInGroup(group: NodeGroupKey): List<Node>
}
