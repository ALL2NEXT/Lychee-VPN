package io.github.all2next.vpn.feature.connection.failover

import android.content.Context
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.database.NodeDao
import io.github.all2next.vpn.core.engine.*
import io.github.all2next.vpn.shared.model.CountryGroupingSourceResolver
import io.github.all2next.vpn.feature.settings.data.SettingsRepository
import io.github.all2next.vpn.shared.model.FailoverTransferStrategy
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal suspend fun resolveFailoverCandidates(
    context: Context,
    strategy: FailoverTransferStrategy?,
    primaryNodeId: String,
    settingsRepository: SettingsRepository
): List<Node> {
    if (strategy == null) return emptyList()
    val dao = AppDatabase.getInstance(context.applicationContext).nodeDao()
    val candidates = when (strategy) {
        is FailoverTransferStrategy.SpecifiedNode ->
            listOfNotNull(dao.getNodeById(strategy.nodeId))
        is FailoverTransferStrategy.SpecifiedGroup -> when (val group = NodeGroupKey.parse(strategy.groupId)) {
            is NodeGroupKey.Subscription -> dao.getSubscriptionNodes().first()
                .filter { it.subscriptionSourceId == group.sourceId }
            is NodeGroupKey.Imported -> dao.getNodesByGroup(group.groupId).first()
            is NodeGroupKey.Country -> countryGroupingNodes(
                dao = dao,
                allNodes = dao.getAllNodes().first(),
                selectedSourceIds = settingsRepository.countryGroupingSourceIds.first()
            ).filter { it.getCountryCode() == group.countryCode }
            null -> emptyList()
        }
        FailoverTransferStrategy.SecondBestTestResult -> {
            val rankedNodes = dao.getAllNodes().first()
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

internal suspend fun countryGroupingNodes(
    dao: NodeDao,
    allNodes: List<Node>,
    selectedSourceIds: Set<String>?
): List<Node> {
    if (selectedSourceIds == null) return allNodes
    val sources = CountryGroupingSourceResolver.resolve(selectedSourceIds)
    val personalNodes = if (sources.personalGroupIds.isEmpty()) {
        emptyList()
    } else {
        dao.getNodesByGroups(sources.personalGroupIds.toList()).first()
    }
    return CountryGroupingSourceResolver.nodes(allNodes, personalNodes, sources)
}
