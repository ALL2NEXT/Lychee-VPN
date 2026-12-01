package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.Node

internal interface OfficialNodeInventory {
    suspend fun readOfficialNodes(): List<Node>
    suspend fun readOfficialSource(sourceId: String): List<Node>
    suspend fun removeOfficialSource(sourceId: String)
    suspend fun removeOfficialNode(sourceId: String, nodeId: String): Boolean
    suspend fun replaceOfficialNodes(nodes: List<Node>)
}
