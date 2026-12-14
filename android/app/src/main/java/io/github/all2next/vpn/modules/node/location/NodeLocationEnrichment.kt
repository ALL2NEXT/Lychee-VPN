package io.github.all2next.vpn.modules.node.location

import android.content.Context
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.modules.node.location.NodeLocationResolver
import io.github.all2next.vpn.shared.model.Node
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class NodeLocationEnrichment(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: NodeRepository,
) {
    private var nodeLocationEnrichmentJob: Job? = null

    fun observe() {
        scope.launch {
            repository.all
                .map { nodes -> nodes.filter { it.country == null } }
                .distinctUntilChangedBy { nodes -> nodes.associate { it.id to it.server } }
                .collect { nodes -> schedule(nodes) }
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
            geoIpDatabase = geoIpDatabase
        ).filter { enrichedNode ->
            val sourceNode = sourceById[enrichedNode.id] ?: return@filter false
            sourceNode.country != enrichedNode.country || sourceNode.countryName != enrichedNode.countryName
        }
        if (updates.isNotEmpty()) repository.updateLocations(updates)
    }
}
