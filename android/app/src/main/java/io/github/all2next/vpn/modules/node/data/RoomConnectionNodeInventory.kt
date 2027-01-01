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
    selectedNodeId: String?
): ConnectionPool {
    fun eligible(node: Node) =
        node.id.isNotBlank() && node.isAvailable && CoreBackends.registry.supports(node)

    val candidates = nodes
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

/**
 * Single candidate resolution path shared by one-shot VPN startup/reload and
 * continuous runtime observation.
 */
internal fun resolveGroupCandidates(
    group: NodeGroupKey,
    settings: ConnectionSettings,
    allNodes: List<Node>,
    personalGroupNodes: List<Node>
): List<Node> = when (group) {
    is NodeGroupKey.Subscription -> allNodes.filter { node ->
        node.source == NodeSource.SUBSCRIPTION &&
            node.subscriptionSourceId == group.sourceId
    }
    is NodeGroupKey.Imported -> personalGroupNodes
    is NodeGroupKey.Region -> {
        val sourceFiltered = CountryGroupingSourceResolver.nodes(
            allNodes = allNodes,
            personalGroupNodes = personalGroupNodes,
            sources = CountryGroupingSourceResolver.resolve(settings.sources)
        )
        if (group.regionCode == GLOBAL_REGION_CODE) {
            sourceFiltered
        } else {
            sourceFiltered.filter { node ->
                (node.getCountryCode() ?: Node.UNKNOWN_COUNTRY) == group.regionCode
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomConnectionNodeInventory(
    context: Context,
    private val preferences: NodeSelectionPreferences = NodeSelectionPreferences(context),
    private val repository: NodeRepository = NodeRepository {
        AppDatabase.getInstance(context).nodeDao()
    }
) : ConnectionNodeInventory {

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

    private fun candidateSources(
        group: NodeGroupKey,
        settings: ConnectionSettings
    ): Flow<Pair<List<Node>, List<Node>>> = when (group) {
        is NodeGroupKey.Subscription -> repository.forOfficialSource(group.sourceId)
            .map { nodes -> nodes to emptyList() }
        is NodeGroupKey.Imported -> repository.forPersonalGroup(group.groupId)
            .map { nodes -> emptyList<Node>() to nodes }
        is NodeGroupKey.Region -> {
            val sources = CountryGroupingSourceResolver.resolve(settings.sources)
            val personalFlow = if (sources.personalGroupIds.isEmpty()) flowOf(emptyList())
            else repository.forPersonalGroups(sources.personalGroupIds.toList())
            combine(repository.all, personalFlow) { allNodes, personalNodes ->
                allNodes to personalNodes
            }
        }
    }

    private suspend fun groupPool(
        group: NodeGroupKey,
        sources: Pair<List<Node>, List<Node>>,
        settings: ConnectionSettings
    ): ConnectionPool {
        val nodes = resolveGroupCandidates(
            group = group,
            settings = settings,
            allNodes = sources.first,
            personalGroupNodes = sources.second
        )
        return compatibleConnectionPool(
            nodes = nodes,
            group = group,
            groupName = groupName(group, nodes),
            automatic = settings.isAutomatic(group),
            selectedNodeId = settings.manualNodeId(group)
        )
    }

    override suspend fun load(
        settings: ConnectionSettings,
        target: ConnectionTarget?
    ): ConnectionPool {
        val group = resolveGroup(settings, target) ?: return ConnectionPool.EMPTY
        val effective = settings.withTarget(group, target)
        return groupPool(
            group = group,
            sources = candidateSources(group, effective).first(),
            settings = effective
        )
    }

    override fun observe(
        group: NodeGroupKey,
        standaloneId: String?
    ): Flow<Pair<ConnectionPool, ConnectionSettings>> =
        preferences.connection.flatMapLatest { settings ->
            val settingsForGroup = settings.withStandalone(standaloneId)
            candidateSources(group, settingsForGroup).map { sources ->
                groupPool(
                    group = group,
                    sources = sources,
                    settings = settingsForGroup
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
