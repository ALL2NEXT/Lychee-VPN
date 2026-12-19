package io.github.all2next.vpn.modules.node.data

import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.core.database.NodeDao
import io.github.all2next.vpn.core.database.NodeLocationUpdate
import io.github.all2next.vpn.modules.node.api.OfficialNodeInventory
import io.github.all2next.vpn.shared.model.Node
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

@OptIn(ExperimentalCoroutinesApi::class)
internal class NodeRepository(private val openDao: suspend () -> NodeDao) : OfficialNodeInventory {
    private val dao = flow { emit(openDao()) }

    val all = dao.flatMapLatest { it.getAllNodes() }
    val official = dao.flatMapLatest { it.getSubscriptionNodes() }
    val officialGroups = dao.flatMapLatest { it.getSubscriptionGroups() }

    fun forOfficialSource(sourceId: String) = dao.flatMapLatest { it.getSubscriptionNodesBySource(sourceId) }

    fun forPersonalGroup(groupId: String) = dao.flatMapLatest { it.getNodesByGroup(groupId) }

    fun forPersonalGroups(groupIds: List<String>) = dao.flatMapLatest { it.getNodesByGroups(groupIds) }

    fun observeById(nodeId: String) = dao.flatMapLatest { it.observeNodeById(nodeId) }

    suspend fun findById(nodeId: String) = openDao().getNodeById(nodeId)

    override suspend fun readOfficialNodes(): List<Node> = openDao().getSubscriptionNodes().first()

    override suspend fun readOfficialSource(sourceId: String): List<Node> =
        openDao().getSubscriptionNodesBySource(sourceId).first()

    override suspend fun removeOfficialSource(sourceId: String) {
        openDao().deleteSubscriptionNodesBySource(sourceId)
    }

    override suspend fun removeOfficialNode(sourceId: String, nodeId: String): Boolean =
        openDao().deleteSubscriptionNodeFromSource(sourceId, nodeId)

    override suspend fun replaceOfficialNodes(nodes: List<Node>) {
        openDao().replaceSubscriptionNodes(nodes)
    }


    suspend fun testMetricResults(mode: NodeTestResultSortMode) = openDao().observeAllHomeNodeTestResults().first()
        .associate { it.nodeId to when (mode) {
            NodeTestResultSortMode.LINK_LOSS -> it.linkLossPercent
            NodeTestResultSortMode.JITTER -> it.jitterMs?.toFloat()
            else -> it.packetLossPercent
        } }

    suspend fun reorder(nodeIds: List<String>, groupId: String?) = openDao().reorderNodesByTestResults(nodeIds, groupId)

    suspend fun updateLocations(nodes: List<Node>) {
        openDao().updateNodeLocations(nodes.map { NodeLocationUpdate(it.id, it.server, it.country, it.countryName) })
    }
}
