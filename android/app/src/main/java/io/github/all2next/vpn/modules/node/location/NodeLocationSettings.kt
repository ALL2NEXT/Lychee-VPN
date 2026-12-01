package io.github.all2next.vpn.modules.node.location

import android.content.Context
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.location.NodeLocationEnrichment
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class NodeLocationSettings(
    context: Context,
    private val scope: CoroutineScope,
    private val preferences: NodeSelectionPreferences,
    private val repository: NodeRepository
) {
    val regionLookupMethods = preferences.regionLookupMethods.stateIn(
        scope,
        SharingStarted.Eagerly,
        RegionLookupMethod.defaultRules
    )

    fun setRegionLookupMethods(methods: List<RegionLookupMethod>) {
        scope.launch { preferences.setRegionLookupMethods(methods) }
    }

    private val nodeLocationEnrichment = NodeLocationEnrichment(
        context = context,
        scope = scope,
        repository = repository,
        currentMethods = { regionLookupMethods.value }
    )


    fun observeChanges() {
        nodeLocationEnrichment.observe(preferences.regionLookupMethods)
    }

    fun schedule(nodes: List<Node>) = nodeLocationEnrichment.schedule(nodes)

    suspend fun scheduleCachedNodes() = schedule(repository.all.first())
}
