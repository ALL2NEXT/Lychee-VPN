package io.github.all2next.vpn.modules.subscription.application

import android.content.Context
import android.util.Log
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.node.api.OfficialNodeInventory
import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.subscription.api.SubscriptionNodeDeleteResult
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import io.github.all2next.vpn.shared.model.NodeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.modules.subscription.api.PersonalSourceActions
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.modules.subscription.data.SubscriptionPreferences
import io.github.all2next.vpn.modules.subscription.official.OfficialSubscriptionRefresh
import io.github.all2next.vpn.modules.subscription.official.SubscriptionDataLoader
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class SubscriptionRefresh(
    context: Context,
    private val scope: CoroutineScope,
    private val preferences: SubscriptionPreferences,
    serviceRequestTimeoutMs: Flow<Long>,
    private val accountManager: AccountAccess,
    private val inventory: OfficialNodeInventory,
    private val selection: NodeSourceSelection,
    private val activeConnectionNode: StateFlow<Node?>,
    isTesting: StateFlow<Boolean>,
    private val personal: PersonalSources,
    onNodesPersisted: (List<Node>) -> Unit,
    private val scheduleCachedNodeLocations: suspend () -> Unit
) : SubscriptionSources, PersonalSourceActions by personal {
    private val subscriptionDataLoader = SubscriptionDataLoader(
        context = context,
        preferences = preferences,
        serviceRequestTimeoutMs = serviceRequestTimeoutMs,
        accountManager = accountManager,
        nodes = inventory,
        activeNode = { activeConnectionNode.value },
        onNodesPersisted = onNodesPersisted
    )

    // UI状态
    override val isLoading = subscriptionDataLoader.isLoading

    // 官方源点击后立即显示动画；私人源在刷新任务开始时登记到同一状态流。
    private val officialSubscriptionRefresh = OfficialSubscriptionRefresh(
        scope = scope,
        subscriptionDataLoader = subscriptionDataLoader,
        requestSession = accountManager::requestSession,
        isTesting = { isTesting.value }
    )
    override val refreshingWarehouseGroupIds = combine(
        subscriptionDataLoader.fetchingSubscriptionSourceIds,
        officialSubscriptionRefresh.pendingSourceRefreshCounts,
        personal.refreshingPersonalSourceCounts
    ) { fetchingSourceIds, pendingRefreshCounts, personalRefreshCounts ->
        fetchingSourceIds + pendingRefreshCounts.keys +
            personalRefreshCounts.keys.map { NodeGroupKey.Imported(it).value }
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())


    override val backendSettings = subscriptionDataLoader.backendSettings

    override fun setAutoRefreshOnStartup(sourceId: String, enabled: Boolean) {
        scope.launch {
            preferences.setAutoRefreshOnStartup(sourceId, enabled)
        }
    }

    suspend fun loadStartupDataAfterAuthentication() {
        val session = accountManager.requestSession() ?: return
        if (accountManager.isOfflineMode()) return
        try {
            val autoRefreshOverrides = preferences.autoRefreshOnStartupOverrides.first()
            if (!officialSubscriptionRefresh.initialize(forceRefresh = true, session = session)) {
                scheduleCachedNodeLocations()
            }
            if (session === accountManager.requestSession()) personal.refreshUserSubscriptionGroupsOnStartup(autoRefreshOverrides)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("SubscriptionRefresh", "Post-authentication startup refresh failed", error)
        }
    }

    override fun refreshNodes(
        sourceId: String?,
        onResult: ((OfficialSubscriptionRefreshResult) -> Unit)?
    ) = officialSubscriptionRefresh.refresh(sourceId, onResult)

    /** 刷新单个官方订阅源，并将结果返回给分组界面。 */
    override fun refreshOfficialSubscription(sourceId: String, onResult: (OfficialSubscriptionRefreshResult) -> Unit) =
        officialSubscriptionRefresh.refresh(sourceId, onResult)

    suspend fun loadCachedSubscriptionList() {
        subscriptionDataLoader.loadCachedSubscriptionList()
    }

    suspend fun refreshAfterAccountChange(forceRefresh: Boolean): Boolean =
        officialSubscriptionRefresh.initialize(forceRefresh = forceRefresh)

    override fun deleteSubscriptionNode(
        node: Node,
        onResult: (SubscriptionNodeDeleteResult) -> Unit
    ) {
        scope.launch {
            if (activeConnectionNode.value?.id == node.id) {
                onResult(SubscriptionNodeDeleteResult.IN_USE)
                return@launch
            }
            val sourceId = node.subscriptionSourceId?.takeIf(String::isNotBlank)
            if (sourceId == null) {
                onResult(SubscriptionNodeDeleteResult.NOT_FOUND)
                return@launch
            }

            val deleted = withContext(Dispatchers.IO) {
                inventory.removeOfficialNode(sourceId, node.id)
            }
            if (!deleted) {
                onResult(SubscriptionNodeDeleteResult.NOT_FOUND)
                return@launch
            }
            selection.clearRemovedNode(node.id)
            onResult(SubscriptionNodeDeleteResult.DELETED)
        }
    }

    /** 浠庢湰鏈虹Щ闄や竴涓畼鏂硅闃呮簮鐨勮妭鐐癸紱杩滅璁㈤槄婧愪粛鍙湪鍚庣画鍒锋柊鏃堕噸鏂板鍏ャ€?*/
    override fun deleteOfficialSubscription(sourceId: String, onResult: (Boolean) -> Unit) {
        scope.launch {
            if (sourceId.isBlank()) {
                onResult(false)
                return@launch
            }

            val sourceNodes = withContext(Dispatchers.IO) {
                inventory.readOfficialSource(sourceId)
            }
            if (sourceNodes.isEmpty()) {
                onResult(false)
                return@launch
            }

            withContext(Dispatchers.IO) {
                inventory.removeOfficialSource(sourceId)
            }

            val sourceNodeIds = sourceNodes.mapTo(mutableSetOf(), Node::id)
            selection.clearRemovedOfficialSource(sourceId, sourceNodeIds)
            onResult(true)
        }
    }
}
