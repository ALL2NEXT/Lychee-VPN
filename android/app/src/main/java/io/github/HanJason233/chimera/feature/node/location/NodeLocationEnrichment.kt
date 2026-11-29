package io.github.HanJason233.chimera.feature.node.location

import android.content.Context
import io.github.HanJason233.chimera.core.database.NodeDao
import io.github.HanJason233.chimera.core.database.NodeLocationUpdate
import io.github.HanJason233.chimera.core.engine.assets.RoutingAssetsRepository
import io.github.HanJason233.chimera.feature.node.location.NodeLocationResolver
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.RegionLookupMethod
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class NodeLocationEnrichment(
    private val context: Context,
    private val scope: CoroutineScope,
    private val nodeDao: suspend () -> NodeDao,
    private val currentMethods: () -> List<RegionLookupMethod>
) {
    private var nodeLocationEnrichmentJob: Job? = null

    fun observe(nodeDaoFlow: Flow<NodeDao>, regionLookupSettings: Flow<List<RegionLookupMethod>>) {
        // 地区查询只使用用户配置的三种方式，不依赖应用后台端点。
        scope.launch {
            nodeDaoFlow.flatMapLatest { dao -> dao.getAllNodes() }
                .map { nodes -> nodes.filter { it.country == null } }
                .distinctUntilChangedBy { nodes -> nodes.associate { it.id to it.server } }
                .collect { nodes -> schedule(nodes) }
        }
        scope.launch {
            // DataStore 也会因其他设置变化而发射；仅查询规则实际变化时才清空并重查地区。
            regionLookupSettings
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    val nodes = nodeDao().getAllNodes().first()
                    if (nodes.isNotEmpty()) {
                        // 旧查询结果不能挡住新的卡片顺序，因此先清空再完整重查。
                        nodeLocationEnrichmentJob?.cancel()
                        nodeLocationEnrichmentJob = null
                        nodeDao().clearNodeLocations()
                        schedule(
                            nodes.map { it.copy(country = null, countryName = null) }
                        )
                    }
                }
        }
    }

    fun schedule(nodes: List<Node>) {
        if (nodes.isEmpty()) {
            nodeLocationEnrichmentJob?.cancel()
            nodeLocationEnrichmentJob = null
            return
        }
        nodeLocationEnrichmentJob?.cancel()
        nodeLocationEnrichmentJob = scope.launch(Dispatchers.IO) {
            delay(1_500)
            enrichAndPersistNodeLocations(nodes)
        }
    }

    private suspend fun enrichAndPersistNodeLocations(nodes: List<Node>) {
        val sourceById = nodes.associateBy(Node::id)
        val geoIpDatabase = File(
            RoutingAssetsRepository.assetDirectory(context),
            "geoip.dat"
        )
        val updates = NodeLocationResolver.enrichNodes(
            nodes = nodes,
            methods = currentMethods(),
            geoIpDatabase = geoIpDatabase
        ).mapNotNull { enrichedNode ->
            val sourceNode = sourceById[enrichedNode.id] ?: return@mapNotNull null
            if (
                sourceNode.country == enrichedNode.country &&
                sourceNode.countryName == enrichedNode.countryName
            ) {
                return@mapNotNull null
            }
            NodeLocationUpdate(
                nodeId = enrichedNode.id,
                country = enrichedNode.country,
                countryName = enrichedNode.countryName
            )
        }
        if (updates.isNotEmpty()) nodeDao().updateNodeLocations(updates)
    }
}
