package io.github.all2next.vpn.modules.node.data

import android.content.Context
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.modules.node.api.ConnectionNodeInventory
import io.github.all2next.vpn.modules.node.grouping.domain.CountryGroupingSourceResolver
import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.PolicySettings
import kotlinx.coroutines.flow.*

internal fun compatiblePool(nodes: List<Node>, standalone: Node? = null): PolicyPool {
    fun eligible(node: Node) = node.id.isNotBlank() && node.isAvailable && CoreBackends.registry.supports(node)
    return buildPolicyPool(nodes.filter(::eligible), standalone?.takeIf(::eligible))
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class RoomConnectionNodeInventory(context: Context) : ConnectionNodeInventory {
    private val preferences = NodeSelectionPreferences(context)
    private val repository = NodeRepository { AppDatabase.getInstance(context).nodeDao() }

    private fun pools(settings: PolicySettings, standaloneId: String?): Flow<PolicyPool> {
        val sources = CountryGroupingSourceResolver.resolve(settings.sources)
        val personal = if (sources.personalGroupIds.isEmpty()) flowOf(emptyList())
            else repository.forPersonalGroups(sources.personalGroupIds.toList())
        return combine(repository.all, personal) { all, imported ->
            compatiblePool(CountryGroupingSourceResolver.nodes(all, imported, sources),
                standaloneId?.let { id -> all.firstOrNull { it.id == id } })
        }
    }

    override suspend fun load(settings: PolicySettings, standaloneId: String?) =
        pools(settings, standaloneId).first()

    override fun observe(standaloneId: String?) = preferences.policy.distinctUntilChanged().flatMapLatest { settings ->
        pools(settings, standaloneId).map { it to settings }
    }

    override suspend fun saveDirect(id: String, group: io.github.all2next.vpn.shared.model.NodeGroupKey) =
        preferences.setSelectedNodeGroup(group, id)

    override suspend fun saveSelectors(selectors: Map<String, String>) = preferences.saveSelectors(selectors)
}
