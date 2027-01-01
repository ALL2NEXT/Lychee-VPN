package io.github.all2next.vpn.modules.node.data

import android.content.Context
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.modules.node.grouping.domain.CountryGroupingSourceResolver
import io.github.all2next.vpn.modules.node.grouping.domain.regionGroupName
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal fun compatibleConnectionPool(
    nodes: List<Node>,
    group: NodeGroupKey,
    groupName: String,
    automatic: Boolean,
    selectedNodeId: String?,
    standalone: Node? = null
): ConnectionPool {
    fun eligible(node: Node) =
        node.id.isNotBlank() && node.isAvailable && CoreBackends.registry.supports(node)

    val candidates = (nodes + listOfNotNull(standalone))
        .filter(::eligible)
        .distinctBy(Node::id)
    return ConnectionPool.fromNodes(
        group = group,
        groupName = groupName,
        nodes = candidates,
        automatic = automatic,
        selectedNodeId = selectedNodeId
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomConnectionNodeInventory(context: Context) : ConnectionNodeInventory {
    private val preferences = NodeSelectionPreferences(context)
    private val repository = NodeRepository { AppDatabase.getInstance(context).nodeDao() }

    private suspend fun resolveGroup(
        settings: ConnectionSettings,
        target: ConnectionTarget?
    ): NodeGroupKey? {
        target?.group?.let { return it }
        settings.selectedGroup?.let { return it }
        repository.officialGroups.first().firstOrNull()?.let {
            return NodeGroupKey.Subscription(it.sourceId)
        }
        return repository.all.first()
            .firstOrNull { it.source == NodeSource.LOCAL_GROUP }
            ?.subscriptionSourceId
            ?.takeIf(String::isNotBlank)
            ?.let(NodeGroupKey::Imported)
    }

    private suspend fun regionNodes(settings: ConnectionSettings): List<Node> {
        val sources = CountryGroupingSourceResolver.resolve(settings.sources)
        val all = repository.all.first()
        val personalNodes = if (sources.personalGroupIds.isEmpty()) emptyList()
        else repository.forPersonalGroups(sources.personalGroupIds.toList()).first()
        return CountryGroupingSourceResolver.nodes(all, personalNodes, sources)
    }

    override suspend fun load(
        settings: ConnectionSettings,
        target: ConnectionTarget?
    ): ConnectionPool {
        val group = resolveGroup(settings, target) ?: return ConnectionPool.EMPTY
        val effective = settings.withTarget(group, target)
        val nodes = when (group) {
            is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId).first()
            is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId).first()
            is NodeGroupKey.Region -> regionNodes(effective)
        }
        val name = groupName(group, nodes)
        return compatibleConnectionPool(
            nodes = nodes,
            group = group,
            groupName = name,
            automatic = effective.isAutomatic(group),
            selectedNodeId = effective.manualNodeId(group)
        )
    }

    override fun observe(
        group: NodeGroupKey,
        standaloneId: String?
    ): Flow<Pair<ConnectionPool, ConnectionSettings>> =
        preferences.connection.flatMapLatest { settings ->
            val settingsForGroup = settings.withStandalone(standaloneId)
            val nodesFlow: Flow<List<Node>> = when (group) {
                is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId)
                is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId)
                is NodeGroupKey.Region -> {
                    val sources = CountryGroupingSourceResolver.resolve(settingsForGroup.sources)
                    val personalFlow = if (sources.personalGroupIds.isEmpty()) flowOf(emptyList())
                    else repository.forPersonalGroups(sources.personalGroupIds.toList())
                    combine(repository.all, personalFlow) { all, personal ->
                        CountryGroupingSourceResolver.nodes(all, personal, sources)
                    }
                }
            }
            nodesFlow.map { allNodes ->
                val nodes = if (group is NodeGroupKey.Region && group.regionCode != GLOBAL_REGION_CODE) {
                    allNodes.filter { it.getCountryCode() == group.regionCode }
                } else {
                    allNodes
                }
                val name = groupName(group, nodes)
                compatibleConnectionPool(
                    nodes = nodes,
                    group = group,
                    groupName = name,
                    automatic = settingsForGroup.isAutomatic(group),
                    selectedNodeId = settingsForGroup.manualNodeId(group)
                ) to settingsForGroup
            }
        }

    private suspend fun groupName(group: NodeGroupKey, nodes: List<Node>): String = when (group) {
        is NodeGroupKey.Subscription -> nodes.firstOrNull()?.subscriptionSourceName
            ?.takeIf(String::isNotBlank) ?: group.sourceId
        is NodeGroupKey.Imported -> repository.personalGroupName(group.groupId) ?: group.groupId
        is NodeGroupKey.Region -> regionGroupName(group.regionCode)
    }

    override suspend fun saveConnectionState(
        group: NodeGroupKey,
        nodeId: String?,
        automatic: Boolean
    ) = preferences.saveConnectionState(group, nodeId, automatic)
}

private fun ConnectionSettings.withTarget(
    group: NodeGroupKey,
    target: ConnectionTarget?
): ConnectionSettings {
    if (target == null) return this
    return copy(
        selectedGroup = group,
        manualNodeIds = target.nodeId?.let { manualNodeIds + (group.value to it) }
            ?: manualNodeIds,
        automaticGroups = when (target.automatic) {
            true -> automaticGroups + group.value
            false -> automaticGroups - group.value
            null -> automaticGroups
        }
    )
}

private fun ConnectionSettings.withStandalone(standaloneId: String?): ConnectionSettings {
    if (standaloneId == null) return this
    val group = selectedGroup ?: return this
    return copy(manualNodeIds = manualNodeIds + (group.value to standaloneId))
}
