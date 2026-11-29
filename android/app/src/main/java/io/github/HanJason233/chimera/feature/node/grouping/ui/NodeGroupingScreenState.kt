package io.github.HanJason233.chimera.feature.node.grouping.ui

import io.github.HanJason233.chimera.shared.model.SubscriptionGroup
import io.github.HanJason233.chimera.core.database.HomeNodeTestResultsEntity
import io.github.HanJason233.chimera.feature.node.grouping.data.LocalGroupNodeDeleteResult
import io.github.HanJason233.chimera.feature.node.grouping.data.LocalGroupNodeEditResult
import io.github.HanJason233.chimera.feature.node.grouping.data.SubscriptionGroupNodeImportResult
import io.github.HanJason233.chimera.feature.node.grouping.data.SubscriptionGroupRefreshResult
import io.github.HanJason233.chimera.feature.node.grouping.data.SubscriptionNodeDeleteResult
import io.github.HanJason233.chimera.feature.node.grouping.domain.NodeTestResultSortMode
import io.github.HanJason233.chimera.feature.node.grouping.model.CountryOption
import io.github.HanJason233.chimera.feature.node.testing.model.SpeedTestProgress
import io.github.HanJason233.chimera.shared.model.ManualGroupTestStage
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.NodeGroupKey
import io.github.HanJason233.chimera.shared.model.NodeGroupSummary
import io.github.HanJason233.chimera.shared.model.NodeTestResultDisplaySelection
import io.github.HanJason233.chimera.shared.model.ProtocolCoreSettings
import io.github.HanJason233.chimera.shared.model.SkinSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

internal interface NodeGroupingScreenState {
    val allSubscriptionNodes: StateFlow<List<Node>>
    val allWarehouseNodes: StateFlow<List<Node>>
    val allNodeTestResults: StateFlow<Map<String, HomeNodeTestResultsEntity>>
    val nodes: StateFlow<List<Node>>
    val selectedNodeId: StateFlow<String?>
    val selectedNodeGroupId: StateFlow<String?>
    val countryGroupingNodes: StateFlow<List<Node>>
    val countryGroupingSourceIds: StateFlow<Set<String>?>
    val countryOptions: StateFlow<List<CountryOption>>
    val warehouseGroupingCountryCodes: StateFlow<Set<String>?>
    val subscriptionGroups: StateFlow<List<SubscriptionGroup>>
    val userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>
    val refreshingWarehouseGroupIds: StateFlow<Set<String>>
    val skinSettings: StateFlow<SkinSettings>
    val protocolCoreSettings: StateFlow<ProtocolCoreSettings>
    val isLoading: StateFlow<Boolean>
    val isTesting: StateFlow<Boolean>
    val lastTestResultSortMode: StateFlow<NodeTestResultSortMode>
    val nodeTestResultDisplaySelection: StateFlow<NodeTestResultDisplaySelection>
    val speedTestProgress: StateFlow<SpeedTestProgress?>
    val testingNodeIds: StateFlow<Set<String>>

    fun observeNodeGroupNodes(groupId: String): Flow<List<Node>>
    fun selectNodeGroup(group: NodeGroupKey)
    fun setSubscriptionSource(sourceId: String)
    fun setCountryGroupingSourceIds(sourceIds: Set<String>)
    fun setWarehouseGroupingCountryCodes(countryCodes: Set<String>?)
    fun setAutoRefreshOnStartup(sourceId: String, enabled: Boolean)
    fun refreshOfficialSubscription(sourceId: String, onResult: (Boolean) -> Unit)
    fun refreshUserSubscriptionGroup(
        groupId: String,
        onResult: (SubscriptionGroupRefreshResult) -> Unit = {}
    )
    fun deleteOfficialSubscription(sourceId: String, onResult: (Boolean) -> Unit = {})
    fun updatePersonalSourceIcon(
        groupId: String,
        iconMode: String,
        customIconUrl: String?,
        localIconFile: String?,
        onResult: (Boolean) -> Unit = {}
    )
    fun importNodeUrisIntoSubscriptionGroup(
        groupId: String,
        input: String,
        onResult: (SubscriptionGroupNodeImportResult, Int) -> Unit = { _, _ -> }
    )
    fun updateLocalGroupNode(
        groupId: String,
        nodeId: String,
        name: String,
        rawLink: String,
        onResult: (LocalGroupNodeEditResult) -> Unit = {}
    )
    fun deleteLocalGroupNode(
        groupId: String,
        nodeId: String,
        onResult: (LocalGroupNodeDeleteResult) -> Unit = {}
    )
    fun deleteSubscriptionNode(
        node: Node,
        onResult: (SubscriptionNodeDeleteResult) -> Unit = {}
    )
    fun runManualGroupTest(groupNodes: List<Node>, stage: ManualGroupTestStage)
    fun clearNodeTestResults(
        groupNodes: List<Node>,
        onComplete: (String, Boolean) -> Unit = { _, _ -> }
    )
    fun sortNodesByTestResults(
        nodes: List<Node>,
        mode: NodeTestResultSortMode,
        groupId: String? = null
    )
}
