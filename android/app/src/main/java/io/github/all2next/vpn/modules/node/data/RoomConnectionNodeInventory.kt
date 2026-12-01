package io.github.all2next.vpn.modules.node.data

import android.content.Context
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.database.NodeDao
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.modules.node.grouping.domain.CountryGroupingSourceResolver
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.modules.node.grouping.domain.WarehouseGroupingCountryResolver
import kotlinx.coroutines.flow.first

internal class RoomConnectionNodeInventory(private val context: Context) : ConnectionNodeInventory {
    private val settings = NodeSelectionPreferences(context)

    override suspend fun findNode(raw: String, name: String): Node {
        val dao = AppDatabase.getInstance(context).nodeDao()
        val all = dao.getAllNodes().first()
        if (raw.isNotBlank() && name != "自动选择") {
            return all.firstOrNull { it.getRawLinkPlain() == raw } ?: error("所选节点已不存在")
        }
        val selectedId = settings.selectedNodeId.first()
        val selectedGroup = NodeGroupKey.parse(settings.selectedNodeGroupId.first())
        val warehouseCountryCodes = settings.warehouseGroupingCountryCodes.first()
        if (selectedGroup is NodeGroupKey.Country) {
            val regionNodes = countryGroupingNodes(
                dao = dao,
                allNodes = all,
                selectedSourceIds = settings.countryGroupingSourceIds.first()
            )
            val candidates = regionNodes.filter {
                it.getCountryCode() == selectedGroup.countryCode
            }
            candidates.firstOrNull { it.id == selectedId && it.type != NodeType.UNKNOWN }
                ?.let { return it }
            return candidates.firstOrNull {
                it.type != NodeType.UNKNOWN && it.server.isNotBlank() && it.port in 1..65535
            } ?: error("没有可用节点")
        }
        WarehouseGroupingCountryResolver.filter(all, warehouseCountryCodes)
            .firstOrNull { it.id == selectedId && it.type != NodeType.UNKNOWN }
            ?.let { return it }
        val candidates = when (selectedGroup) {
            is NodeGroupKey.Country -> emptyList()
            is NodeGroupKey.Subscription -> {
                val nodes = dao.getSubscriptionNodes().first()
                nodes.filter { it.subscriptionSourceId == selectedGroup.sourceId }.ifEmpty { nodes }
            }
            is NodeGroupKey.Imported -> dao.getNodesByGroup(selectedGroup.groupId).first()
            null -> dao.getSubscriptionNodes().first()
        }
        return WarehouseGroupingCountryResolver
            .filter(candidates, warehouseCountryCodes)
            .firstOrNull { it.type != NodeType.UNKNOWN && it.server.isNotBlank() && it.port in 1..65535 }
            ?: error("没有可用节点")
    }

    private suspend fun dao(): NodeDao = AppDatabase.getInstance(context).nodeDao()

    override suspend fun findById(id: String): Node? = dao().getNodeById(id)

    override suspend fun allNodes(): List<Node> = dao().getAllNodes().first()

    override suspend fun nodesInGroup(group: NodeGroupKey): List<Node> {
        val dao = dao()
        return when (group) {
            is NodeGroupKey.Subscription -> dao.getSubscriptionNodes().first()
                .filter { it.subscriptionSourceId == group.sourceId }
            is NodeGroupKey.Imported -> dao.getNodesByGroup(group.groupId).first()
            is NodeGroupKey.Country -> countryGroupingNodes(
                dao, dao.getAllNodes().first(), settings.countryGroupingSourceIds.first()
            ).filter { it.getCountryCode() == group.countryCode }
        }
    }

    private suspend fun countryGroupingNodes(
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
}
