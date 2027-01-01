package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.SkinSettings
import kotlinx.coroutines.flow.StateFlow

internal class NodeGroupingScreenState(
    private val groups: NodeGroups,
    tests: NodeTests,
    sources: SubscriptionSources,
    val runtime: StateFlow<ConnectionRuntime?>,
    val onConnectionSelected: (ConnectionTarget) -> Unit,
    val applyChanges: () -> Unit,
    val skinSettings: StateFlow<SkinSettings>
) : NodeGroups by groups, NodeTests by tests, SubscriptionSources by sources {
    fun setRegionGroupingSourceIds(sourceIds: Set<String>) {
        groups.setRegionGroupingSourceIds(
            sourceIds,
            userSubscriptionGroups.value.mapTo(mutableSetOf()) { it.id }
        )
    }
}
