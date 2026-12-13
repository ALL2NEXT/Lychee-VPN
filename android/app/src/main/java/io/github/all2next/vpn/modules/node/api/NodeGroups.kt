package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

internal interface NodeSelection {
    val currentNode: StateFlow<Node?>
    suspend fun selectedNodeForConnection(): Node?
    suspend fun saveSelectedNode(nodeId: String, group: NodeGroupKey? = null)
}

internal interface NodeGroups : NodeSelection {
    val autoSelect: StateFlow<Boolean?>
    fun setAutoSelect(enabled: Boolean)
    val allSubscriptionNodes: StateFlow<List<Node>>
    val allWarehouseNodes: StateFlow<List<Node>>
    val nodes: StateFlow<List<Node>>
    val selectedNodeId: StateFlow<String?>
    val selectedNodeGroupId: StateFlow<String?>
    val countryGroupingNodes: StateFlow<List<Node>>
    val countryGroupingSourceIds: StateFlow<Set<String>?>
    val countryOptions: StateFlow<List<CountryOption>>
    val warehouseGroupingCountryCodes: StateFlow<Set<String>?>
    val subscriptionGroups: StateFlow<List<SubscriptionGroup>>

    fun observeNodeGroupNodes(groupId: String): Flow<List<Node>>
    fun observeFailoverTargetGroupNodes(groupId: String): Flow<List<Node>>
    fun selectNodeGroup(group: NodeGroupKey)
    fun setSubscriptionSource(sourceId: String)
    fun setCountryGroupingSourceIds(sourceIds: Set<String>, personalGroupIds: Set<String>)
    fun setWarehouseGroupingCountryCodes(countryCodes: Set<String>?)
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
