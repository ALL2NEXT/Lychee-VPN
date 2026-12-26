package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.shared.model.SkinSettings
import kotlinx.coroutines.flow.StateFlow

internal class NodeGroupingScreenState(
    private val groups: NodeGroups,
    tests: NodeTests,
    sources: SubscriptionSources,
    val runtime: StateFlow<io.github.all2next.vpn.shared.model.PolicyRuntime?>,
    val selectPolicy: (Map<String, String>) -> Unit,
    val applyChanges: () -> Unit,
    val measure: (String) -> Unit,
    val skinSettings: StateFlow<SkinSettings>,
) : NodeGroups by groups, NodeTests by tests, SubscriptionSources by sources {
    fun setCountryGroupingSourceIds(sourceIds: Set<String>) {
        groups.setCountryGroupingSourceIds(sourceIds, userSubscriptionGroups.value.mapTo(mutableSetOf()) { it.id })
    }
}
