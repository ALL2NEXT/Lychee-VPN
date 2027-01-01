package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

internal interface NodeSelection {
    val currentNode: StateFlow<Node?>
    suspend fun selectedNodeForConnection(): Node?
    suspend fun connectionTargetForConnection(): ConnectionTarget?
    suspend fun saveConnectionTarget(target: ConnectionTarget)
    suspend fun saveSelectedNode(nodeId: String, group: NodeGroupKey? = null)
}

internal interface NodeGroups : NodeSelection {
    val connectionGroups: StateFlow<List<ConnectionGroup>>
    val selectedConnectionPool: StateFlow<ConnectionPool>
    val connectionSettings: StateFlow<ConnectionSettings>
    val allSubscriptionNodes: StateFlow<List<Node>>
    val allWarehouseNodes: StateFlow<List<Node>>
    val nodes: StateFlow<List<Node>>
    val selectedNodeId: StateFlow<String?>
    val selectedNodeGroupId: StateFlow<String?>
    val regionGroupingNodes: StateFlow<List<Node>>
    val regionGroupingSourceIds: StateFlow<Set<String>?>
    val subscriptionGroups: StateFlow<List<SubscriptionGroup>>

    fun observeNodeGroupNodes(groupId: String): Flow<List<Node>>
    fun selectNodeGroup(group: NodeGroupKey)
    fun setRegionGroupingSourceIds(sourceIds: Set<String>, personalGroupIds: Set<String>)
    fun sortNodesByTestResults(
        nodes: List<Node>,
        mode: NodeTestResultSortMode,
        groupId: String? = null
    )
}

internal interface NodeSourceSelection {
    suspend fun chooseImportedSource(groupId: String)
    suspend fun readStoredGroupId(): String?
    suspend fun clearRemovedNode(nodeId: String)
    suspend fun clearRemovedOfficialSource(sourceId: String, removedNodeIds: Set<String>)
    suspend fun clearRemovedPersonalSource(groupId: String, previouslySelectedGroupId: String?)
}
