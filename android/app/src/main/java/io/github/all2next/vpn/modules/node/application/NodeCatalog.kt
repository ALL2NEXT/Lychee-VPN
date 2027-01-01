package io.github.all2next.vpn.modules.node.application

import android.util.Log
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.data.compatibleConnectionPool
import io.github.all2next.vpn.modules.node.grouping.domain.CountryGroupingSourceResolver
import io.github.all2next.vpn.modules.node.grouping.domain.NodeTestResultOrdering
import io.github.all2next.vpn.modules.node.grouping.domain.SubscriptionGroupingStrategy
import io.github.all2next.vpn.modules.node.grouping.domain.buildRegionGroups
import io.github.all2next.vpn.modules.node.grouping.domain.regionGroupName
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
internal class NodeCatalog(
    private val scope: CoroutineScope,
    private val preferences: NodeSelectionPreferences,
    private val repository: NodeRepository,
    private val activeConnectionNode: StateFlow<Node?>,
    private val runtime: StateFlow<ConnectionRuntime?>
) : NodeGroups, NodeSourceSelection {
    override val subscriptionGroups = repository.officialGroups
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val storedSubscriptionSourceId = preferences.selectedSubscriptionSourceId
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val activeSubscriptionSourceId = combine(
        subscriptionGroups,
        storedSubscriptionSourceId
    ) { groups, storedId ->
        SubscriptionGroupingStrategy.resolveActiveSourceId(groups, storedId)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    override val selectedNodeGroupId: StateFlow<String?> = combine(
        preferences.selectedNodeGroupId,
        activeSubscriptionSourceId
    ) { groupId, sourceId ->
        NodeGroupKey.parse(groupId)?.value
            ?: sourceId?.let { NodeGroupKey.Subscription(it).value }
    }.stateIn(scope, SharingStarted.Eagerly, null)


    override val allSubscriptionNodes =
        repository.official.stateIn(scope, SharingStarted.Eagerly, emptyList())
    override val allWarehouseNodes =
        repository.all.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val regionGroupingSourceIds = preferences.regionGroupingSourceIds
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val regionGroupingSources = regionGroupingSourceIds
        .map(CountryGroupingSourceResolver::resolve)

    override val regionGroupingNodes: StateFlow<List<Node>> =
        combine(allWarehouseNodes, regionGroupingSources) { allNodes, sources -> allNodes to sources }
            .flatMapLatest { (allNodes, sources) ->
                if (sources.personalGroupIds.isEmpty()) {
                    flowOf(
                        CountryGroupingSourceResolver.nodes(
                            allNodes = allNodes,
                            personalGroupNodes = emptyList(),
                            sources = sources
                        )
                    )
                } else {
                    repository.forPersonalGroups(sources.personalGroupIds.toList()).map { personalNodes ->
                        CountryGroupingSourceResolver.nodes(
                            allNodes = allNodes,
                            personalGroupNodes = personalNodes,
                            sources = sources
                        )
                    }
                }
            }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val connectionGroups: StateFlow<List<ConnectionGroup>> =
        regionGroupingNodes.map { nodes ->
            buildRegionGroups(
                nodes.filter { it.isAvailable && CoreBackends.registry.supports(it) }
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val connectionSettings: StateFlow<ConnectionSettings> =
        preferences.connection.stateIn(scope, SharingStarted.Eagerly, ConnectionSettings())

    override val selectedConnectionPool: StateFlow<ConnectionPool> =
        combine(selectedNodeGroupId, connectionSettings) { groupId, settings ->
            NodeGroupKey.parse(groupId)?.let { it to settings }
        }.flatMapLatest { pair ->
            val (group, settings) = pair ?: return@flatMapLatest flowOf(ConnectionPool.EMPTY)
            when (group) {
                is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId).map { nodes ->
                    val name = nodes.firstOrNull()?.subscriptionSourceName
                        ?.takeIf(String::isNotBlank) ?: group.sourceId
                    compatibleConnectionPool(
                        nodes, group, name,
                        settings.isAutomatic(group), settings.manualNodeId(group)
                    )
                }
                is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId).map { nodes ->
                    val name = repository.personalGroupName(group.groupId) ?: group.groupId
                    compatibleConnectionPool(
                        nodes, group, name,
                        settings.isAutomatic(group), settings.manualNodeId(group)
                    )
                }
                is NodeGroupKey.Region -> regionGroupingNodes.map { allNodes ->
                    val nodes = if (group.regionCode == GLOBAL_REGION_CODE) allNodes
                    else allNodes.filter { it.getCountryCode() == group.regionCode }
                    compatibleConnectionPool(
                        nodes, group, regionGroupName(group.regionCode),
                        settings.isAutomatic(group), settings.manualNodeId(group)
                    )
                }
            }
        }.stateIn(scope, SharingStarted.Eagerly, ConnectionPool.EMPTY)

    private val subscriptionNodes: Flow<List<Node>> = activeSubscriptionSourceId
        .flatMapLatest { sourceId ->
            if (sourceId.isNullOrBlank()) repository.official
            else repository.forOfficialSource(sourceId)
        }

    override fun observeNodeGroupNodes(groupId: String): Flow<List<Node>> =
        repository.forPersonalGroup(groupId)

    private val importedNodes: Flow<List<Node>> = selectedNodeGroupId.flatMapLatest { groupId ->
        val group = NodeGroupKey.parse(groupId) as? NodeGroupKey.Imported
        if (group == null) flowOf(emptyList())
        else repository.forPersonalGroup(group.groupId)
    }

    private val visibleNodes: Flow<List<Node>> = combine(
        subscriptionNodes,
        importedNodes,
        regionGroupingNodes,
        selectedNodeGroupId
    ) { subscription, imported, warehouseNodes, groupId ->
        when (val group = NodeGroupKey.parse(groupId)) {
            is NodeGroupKey.Imported -> imported
            is NodeGroupKey.Region -> {
                if (group.regionCode == GLOBAL_REGION_CODE) warehouseNodes
                else warehouseNodes.filter { it.getCountryCode() == group.regionCode }
            }
            else -> subscription
        }
    }

    override val nodes: StateFlow<List<Node>> = combine(
        visibleNodes,
        activeConnectionNode
    ) { visible, connectedNode ->
        sortNodesForList(visible, pinnedNodeId = connectedNode?.id)
    }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Lazily, emptyList())

    private val _isInitialized = kotlinx.coroutines.flow.MutableStateFlow(false)

    override val selectedNodeId: StateFlow<String?> = combine(
        selectedConnectionPool,
        _isInitialized,
        runtime
    ) { pool, initialized, state ->
        when {
            state != null -> state.pool.nodes[state.selectorTarget]?.id
            initialized -> pool.selectedNodeId
            else -> null
        }
    }.stateIn(scope, SharingStarted.Lazily, null)

    private val selectedNodeFromDatabase = selectedNodeId
        .flatMapLatest { selectedId ->
            if (selectedId == null) flowOf(null)
            else repository.observeById(selectedId)
        }

    override val currentNode: StateFlow<Node?> = combine(
        selectedNodeFromDatabase,
        runtime
    ) { databaseNode, state ->
        if (state != null) state.exit() else databaseNode
    }.stateIn(scope, SharingStarted.Lazily, null)

    private fun sortNodesForList(
        list: List<Node>,
        pinnedNodeId: String? = null
    ): List<Node> = list.sortedWith(
        compareByDescending<Node> { it.id == pinnedNodeId }
            .thenBy { it.sortOrder }
    )

    override fun sortNodesByTestResults(
        nodes: List<Node>,
        mode: NodeTestResultSortMode,
        groupId: String?
    ) {
        scope.launch {
            val nodesToSort = if (groupId == null) nodes
            else repository.forPersonalGroup(groupId).first()
            val orderedNodeIds = NodeTestResultOrdering.sort(nodesToSort, mode).map(Node::id)
            if (orderedNodeIds.isEmpty()) return@launch
            try {
                withContext(Dispatchers.IO) {
                    repository.reorder(orderedNodeIds, groupId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("NodeCatalog", "Failed to sort nodes by test results", error)
            }
        }
    }

    override fun setRegionGroupingSourceIds(
        sourceIds: Set<String>,
        personalGroupIds: Set<String>
    ) {
        scope.launch {
            val allSourceIds = buildSet {
                subscriptionGroups.value.forEach {
                    add(NodeGroupKey.Subscription(it.sourceId).value)
                }
                addAll(personalGroupIds)
            }
            preferences.setRegionGroupingSourceIds(
                sourceIds.takeUnless { it.containsAll(allSourceIds) }
            )
        }
    }

    suspend fun currentNodeListSnapshot(
        includePersonalWhenUngrouped: Boolean = false
    ): List<Node> = withContext(Dispatchers.Default) {
        val group = NodeGroupKey.parse(preferences.selectedNodeGroupId.first())
            ?: activeSubscriptionSourceId.value?.let(NodeGroupKey::Subscription)
        val snapshot = when (group) {
            is NodeGroupKey.Region -> regionGroupingNodes.first().filter {
                group.regionCode == GLOBAL_REGION_CODE || it.getCountryCode() == group.regionCode
            }
            is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId).first()
            is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId).first()
            null -> if (includePersonalWhenUngrouped) repository.all.first()
            else repository.official.first()
        }
        sortNodesForList(snapshot)
    }

    fun markInitialized() {
        _isInitialized.value = true
    }

    override suspend fun connectionTargetForConnection(): ConnectionTarget? {
        val settings = preferences.connection.first()
        val group = settings.selectedGroup
            ?: activeSubscriptionSourceId.value?.let(NodeGroupKey::Subscription)
            ?: return null
        return ConnectionTarget(group, settings.manualNodeId(group), settings.isAutomatic(group))
    }

    override suspend fun canConnect(target: ConnectionTarget): Boolean =
        selectionGroupNodes(target.group).any { node ->
            (target.nodeId == null || target.nodeId == node.id) &&
                node.isAvailable && io.github.all2next.vpn.core.engine.CoreBackends.registry.supports(node)
        }

    private suspend fun selectionGroupNodes(group: NodeGroupKey?): List<Node> = when (group) {
        is NodeGroupKey.Region -> regionGroupingNodes.first().filter {
            group.regionCode == GLOBAL_REGION_CODE || it.getCountryCode() == group.regionCode
        }
        is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId).first()
        is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId).first()
        null -> emptyList()
    }

    override suspend fun saveConnectionTarget(target: ConnectionTarget) {
        val group = target.group ?: return
        preferences.saveConnectionState(group, target.nodeId, target.automatic == true || target.nodeId == null)
    }

    override suspend fun chooseImportedSource(groupId: String) {
        preferences.setSelectedNodeGroup(NodeGroupKey.Imported(groupId))
    }

    override suspend fun readStoredGroupId(): String? =
        preferences.selectedNodeGroupId.first()

    override suspend fun clearRemovedNode(nodeId: String) {
        preferences.clearManualNode(nodeId)
    }

    override suspend fun clearRemovedOfficialSource(
        sourceId: String,
        removedNodeIds: Set<String>
    ) {
        removedNodeIds.forEach { preferences.clearManualNode(it) }
        preferences.removeGroupState(NodeGroupKey.Subscription(sourceId))
        if (preferences.selectedSubscriptionSourceId.first() == sourceId) {
            preferences.setSelectedSubscriptionSourceId(null)
        }
    }

    override suspend fun clearRemovedPersonalSource(
        groupId: String,
        previouslySelectedGroupId: String?
    ) {
        if (previouslySelectedGroupId != NodeGroupKey.Imported(groupId).value) return
        preferences.removeGroupState(NodeGroupKey.Imported(groupId))
    }
}
