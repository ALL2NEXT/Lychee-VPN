package io.github.all2next.vpn.modules.node.application

import android.util.Log
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.api.CountryGroupingStrategy
import io.github.all2next.vpn.modules.node.grouping.domain.NodeTestResultOrdering
import io.github.all2next.vpn.modules.node.grouping.domain.SubscriptionGroupingStrategy
import io.github.all2next.vpn.modules.node.grouping.domain.CountryGroupingSourceResolver
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.modules.node.grouping.domain.WarehouseGroupingCountryResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class NodeCatalog(
    private val scope: CoroutineScope,
    private val preferences: NodeSelectionPreferences,
    private val repository: NodeRepository,
    private val activeConnectionNode: StateFlow<Node?>,
) : NodeGroups, NodeSourceSelection {
    override val autoSelect = preferences.autoSelect.stateIn(scope, SharingStarted.Eagerly, null)

    override fun setAutoSelect(enabled: Boolean) {
        scope.launch { preferences.setAutoSelect(enabled) }
    }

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

    /** 所有节点组共用的当前选中标识，仅由统一节点组字段决定。 */
    override val selectedNodeGroupId: StateFlow<String?> = combine(
        preferences.selectedNodeGroupId,
        activeSubscriptionSourceId
    ) { groupId, sourceId ->
        NodeGroupKey.parse(groupId)?.value
            ?: sourceId?.let { NodeGroupKey.Subscription(it).value }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** DataStore 持久化完成前，暂存刚选中的节点组供连接和测速流程使用。 */
    private val pendingSelectedNodeGroup = MutableStateFlow<NodeGroupKey?>(null)

    override val allSubscriptionNodes = repository.official.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** 数据库中的全部节点；地区组会再按已选仓库源筛选。 */
    override val allWarehouseNodes = repository.all.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val countryGroupingSourceIds = preferences.countryGroupingSourceIds
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** 仓库源页面的地区筛选；首次使用时包含全部地区。 */
    override val warehouseGroupingCountryCodes = preferences.warehouseGroupingCountryCodes
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val countryGroupingSources = countryGroupingSourceIds
        .map(CountryGroupingSourceResolver::resolve)

    /** 地区组只汇总所选仓库源中的节点；首次使用时包含全部官方源和私人源。 */
    override val countryGroupingNodes: StateFlow<List<Node>> =
        combine(allWarehouseNodes, countryGroupingSources) { allNodes, sources ->
            allNodes to sources
        }.flatMapLatest { (allNodes, sources) ->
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

    override val countryOptions = countryGroupingNodes
        .map(CountryGroupingStrategy::groups)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val subscriptionNodes: Flow<List<Node>> = activeSubscriptionSourceId
        .flatMapLatest { sourceId ->
            if (sourceId.isNullOrBlank()) repository.official else repository.forOfficialSource(sourceId)
        }
        .combine(warehouseGroupingCountryCodes) { nodes, countryCodes ->
            WarehouseGroupingCountryResolver.filter(nodes, countryCodes)
        }

    /** 仓库源详情页使用的私人源节点流。 */
    override fun observeNodeGroupNodes(groupId: String): Flow<List<Node>> =
        repository.forPersonalGroup(groupId)
            .combine(warehouseGroupingCountryCodes) { nodes, countryCodes ->
                WarehouseGroupingCountryResolver.filter(nodes, countryCodes)
            }

    /** 按故障转移指定组加载组内节点，避免在线路选择入口展示全部节点。 */
    override fun observeFailoverTargetGroupNodes(groupId: String): Flow<List<Node>> =
        when (val group = NodeGroupKey.parse(groupId)) {
            is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId)
            is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId)
            is NodeGroupKey.Country -> countryGroupingNodes.map { nodes ->
                nodes.filter { it.getCountryCode() == group.countryCode }
            }
            null -> flowOf(emptyList())
        }

    /** 当前选中私人源的节点；没有选中私人源时不参与主页列表。 */
    private val importedNodes: Flow<List<Node>> = selectedNodeGroupId.flatMapLatest { groupId ->
        val group = NodeGroupKey.parse(groupId) as? NodeGroupKey.Imported
        if (group == null) {
            flowOf(emptyList())
        } else {
            repository.forPersonalGroup(group.groupId)
        }
    }

    private val visibleNodes: Flow<List<Node>> = combine(
        subscriptionNodes,
        importedNodes,
        countryGroupingNodes,
        selectedNodeGroupId
    ) { subscription: List<Node>, imported: List<Node>, warehouseNodes: List<Node>, groupId: String? ->
        when (val group = NodeGroupKey.parse(groupId)) {
            is NodeGroupKey.Imported -> imported
            is NodeGroupKey.Country -> warehouseNodes.filter {
                it.getCountryCode() == group.countryCode
            }
            else -> subscription
        }
    }

    override val nodes: StateFlow<List<Node>> = combine(
        visibleNodes,
        activeConnectionNode
    ) { visibleNodes: List<Node>, connectedNode: Node? ->
        sortNodesForList(visibleNodes, pinnedNodeId = connectedNode?.id)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
        scope,
        SharingStarted.Lazily,
        emptyList()
    )

    // 初始化完成标志 - 用于防止 UI 闪烁
    private val _isInitialized = MutableStateFlow(false)

    override val selectedNodeId = combine(
        preferences.selectedNodeId,
        _isInitialized,
        activeConnectionNode
    ) { nodeId, initialized, connectedNode ->
        // 只有在初始化完成后才发出真实值，否则返回 null
        if (initialized) connectedNode?.id ?: nodeId else null
    }.stateIn(
        scope,
        SharingStarted.Lazily,
        null
    )

    private val selectedNodeFromDatabase = selectedNodeId
        .flatMapLatest { selectedId ->
            if (selectedId == null) {
                flowOf(null)
            } else {
                repository.observeById(selectedId)
            }
        }

    override val currentNode = combine(
        selectedNodeFromDatabase,
        activeConnectionNode
    ) { databaseNode, connectedNode ->
        when {
            connectedNode == null -> databaseNode
            databaseNode?.id == connectedNode.id -> databaseNode
            else -> connectedNode
        }
    }
        .stateIn(scope, SharingStarted.Lazily, null)

    private fun sortNodesForList(
        list: List<Node>,
        pinnedNodeId: String? = null
    ): List<Node> {
        return list.sortedWith(
            compareByDescending<Node> { it.id == pinnedNodeId }
                .thenBy { it.sortOrder }
        )
    }

    /** 供线路信息页根据最后完成的测试阶段排列节点。 */
    private fun sortNodesByTestResult(
        list: List<Node>,
        mode: NodeTestResultSortMode
    ): List<Node> = NodeTestResultOrdering.sort(list, mode)

    /** 仅在用户从节点列表手动触发时，按测试结果保存节点顺序。 */
    override fun sortNodesByTestResults(
        nodes: List<Node>,
        mode: NodeTestResultSortMode,
        groupId: String?
    ) {
        scope.launch {
            val nodesToSort = if (groupId == null) {
                nodes
            } else {
                repository.forPersonalGroup(groupId).first()
            }
            val orderedNodeIds = sortNodesByTestResult(nodesToSort, mode).map(Node::id)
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

    /** 统一选择节点组，并同步当前连接流程需要的筛选字段。 */
    override fun selectNodeGroup(group: NodeGroupKey) {
        pendingSelectedNodeGroup.value = group
        scope.launch {
            persistSelectedNodeGroup(group)
        }
    }

    private suspend fun persistSelectedNodeGroup(group: NodeGroupKey) {
        try {
            preferences.setSelectedNodeGroup(group)
        } finally {
            if (pendingSelectedNodeGroup.value == group) {
                pendingSelectedNodeGroup.value = null
            }
        }
    }

    override fun setSubscriptionSource(sourceId: String) {
        selectNodeGroup(NodeGroupKey.Subscription(sourceId))
    }

    override fun setWarehouseGroupingCountryCodes(countryCodes: Set<String>?) {
        scope.launch {
            preferences.setWarehouseGroupingCountryCodes(countryCodes)
        }
    }

    override fun setCountryGroupingSourceIds(sourceIds: Set<String>, personalGroupIds: Set<String>) {
        scope.launch {
            val allSourceIds = buildSet {
                subscriptionGroups.value.forEach {
                    add(NodeGroupKey.Subscription(it.sourceId).value)
                }
                addAll(personalGroupIds)
            }
            preferences.setCountryGroupingSourceIds(
                sourceIds.takeUnless { it.containsAll(allSourceIds) }
            )
        }
    }

    suspend fun currentNodeListSnapshot(includePersonalWhenUngrouped: Boolean = false): List<Node> = withContext(Dispatchers.Default) {
        val selectedGroup = pendingSelectedNodeGroup.value
            ?: NodeGroupKey.parse(preferences.selectedNodeGroupId.first())
            ?: run {
                    val groups = repository.officialGroups.first()
                val sourceId = SubscriptionGroupingStrategy.resolveActiveSourceId(
                    groups,
                    preferences.selectedSubscriptionSourceId.first()
                )
                sourceId?.let { NodeGroupKey.Subscription(it) }
            }
        val snapshot = when (selectedGroup) {
            is NodeGroupKey.Country -> countryGroupingNodes.first().filter {
                it.getCountryCode() == selectedGroup.countryCode
            }
            is NodeGroupKey.Subscription -> repository.forOfficialSource(selectedGroup.sourceId)
                .first()
            is NodeGroupKey.Imported -> repository.forPersonalGroup(selectedGroup.groupId).first()
            null -> if (includePersonalWhenUngrouped) repository.all.first() else repository.official.first()
        }
        sortNodesForList(
            WarehouseGroupingCountryResolver.filter(
                snapshot,
                warehouseGroupingCountryCodes.value.takeIf {
                    selectedGroup !is NodeGroupKey.Country
                }
            )
        )
    }

    fun markInitialized() {
        _isInitialized.value = true
    }

    override suspend fun selectedNodeForConnection(): Node? {
        val selectedId = preferences.selectedNodeId.first()
        val candidates = currentNodeListSnapshot(includePersonalWhenUngrouped = true)
        return selectedId
            ?.let { repository.findById(it) }
            ?.takeIf { candidate -> candidates.any { it.id == candidate.id } }
            ?: candidates.firstOrNull { it.isAvailable }
    }

    override suspend fun saveSelectedNode(nodeId: String, group: NodeGroupKey?) {
        if (group == null) preferences.setSelectedNodeId(nodeId)
        else preferences.setSelectedNodeGroup(group, nodeId)
    }

    override suspend fun chooseImportedSource(groupId: String) {
        preferences.setSelectedNodeGroup(NodeGroupKey.Imported(groupId))
    }

    override suspend fun readStoredGroupId(): String? = preferences.selectedNodeGroupId.first()

    override suspend fun clearRemovedNode(nodeId: String) {
        if (preferences.selectedNodeId.first() == nodeId) preferences.setSelectedNodeId(null)
    }

    override suspend fun clearRemovedOfficialSource(sourceId: String, removedNodeIds: Set<String>) {
        if (preferences.selectedNodeId.first() in removedNodeIds) {
            preferences.setSelectedNodeId(null)
        }
        if (preferences.selectedNodeGroupId.first() == NodeGroupKey.Subscription(sourceId).value) {
            preferences.setSelectedNodeGroupId(null)
        }
        if (preferences.selectedSubscriptionSourceId.first() == sourceId) {
            preferences.setSelectedSubscriptionSourceId(null)
        }
    }

    override suspend fun clearRemovedPersonalSource(groupId: String, previouslySelectedGroupId: String?) {
        if (previouslySelectedGroupId != NodeGroupKey.Imported(groupId).value) return
        val fallbackSourceId = activeSubscriptionSourceId.value
        preferences.setSelectedCountryCode(null)
        preferences.setSelectedSubscriptionSourceId(fallbackSourceId)
        preferences.setSelectedNodeGroupId(
            fallbackSourceId?.takeIf(String::isNotBlank)?.let { NodeGroupKey.Subscription(it).value }
        )
        preferences.setSelectedNodeId(null)
    }
}
