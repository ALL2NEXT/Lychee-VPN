package io.github.all2next.vpn.modules.subscription.api

import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import kotlinx.coroutines.flow.StateFlow

internal data class GroupSettings(
    val name: String,
    val subscription: SubscriptionSettings? = null
)

internal data class SubscriptionSettings(
    val url: String,
    val userAgentMode: PersonalSourceUserAgentMode = PersonalSourceUserAgentMode.AUTO,
    val customUserAgent: String? = null,
    val autoRefreshOnStartup: Boolean = false,
    val deduplicate: Boolean = true
)

internal interface PersonalSourceActions {
    val userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>

    fun createGroup(settings: GroupSettings, onResult: (GroupSaveResult) -> Unit)
    fun updateGroup(groupId: String, settings: GroupSettings, onResult: (GroupSaveResult) -> Unit)
    fun moveGroup(groupId: String, up: Boolean)

    fun importNodes(
        groupId: String,
        input: String,
        onResult: (SubscriptionGroupNodeImportResult, Int) -> Unit = { _, _ -> }
    )

    fun updateLocalGroupNode(
        groupId: String,
        nodeId: String,
        name: String,
        rawLink: String,
        onResult: (LocalGroupNodeEditResult) -> Unit = {}
    )

    fun deleteLocalGroupNode(
        groupId: String,
        nodeId: String,
        onResult: (LocalGroupNodeDeleteResult) -> Unit = {}
    )


    fun refreshUserSubscriptionGroup(
        groupId: String,
        onResult: (SubscriptionGroupRefreshResult) -> Unit = {}
    )

    fun deleteSubscriptionGroup(groupId: String, onResult: (Boolean) -> Unit = {})

    fun updatePersonalSourceIcon(
        groupId: String,
        iconMode: String,
        customIconUrl: String?,
        localIconFile: String?,
        onResult: (Boolean) -> Unit = {}
    )

}

internal interface SubscriptionSources : PersonalSourceActions {
    val isLoading: StateFlow<Boolean>
    val backendSettings: StateFlow<BackendAppSettings>
    val refreshingWarehouseGroupIds: StateFlow<Set<String>>

    fun refreshNodes(
        sourceId: String? = null,
        onResult: ((OfficialSubscriptionRefreshResult) -> Unit)? = null
    )
    fun refreshOfficialSubscription(sourceId: String, onResult: (OfficialSubscriptionRefreshResult) -> Unit)
    fun deleteSubscriptionNode(
        node: Node,
        onResult: (SubscriptionNodeDeleteResult) -> Unit = {}
    )
    fun deleteOfficialSubscription(sourceId: String, onResult: (Boolean) -> Unit = {})
}

internal enum class OfficialSubscriptionRefreshResult {
    UPDATED,
    SECURITY_BLOCKED,
    FAILED,
    BUSY
}
