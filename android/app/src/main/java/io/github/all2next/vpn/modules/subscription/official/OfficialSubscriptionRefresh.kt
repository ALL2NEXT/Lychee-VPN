package io.github.all2next.vpn.modules.subscription.official

import io.github.all2next.vpn.shared.model.BackendSessionRef
import io.github.all2next.vpn.shared.tasks.GlobalTestExecution
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class OfficialSubscriptionRefresh(
    private val scope: CoroutineScope,
    private val subscriptionDataLoader: SubscriptionDataLoader,
    private val requestSession: () -> BackendSessionRef?,
    private val isTesting: () -> Boolean
) {
    private val _pendingSourceRefreshCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val pendingSourceRefreshCounts = _pendingSourceRefreshCounts.asStateFlow()

    fun refresh(
        sourceId: String?,
        onResult: ((OfficialSubscriptionRefreshResult) -> Unit)?
    ) {
        val session = requestSession() ?: run { onResult?.invoke(OfficialSubscriptionRefreshResult.FAILED); return }
        val pendingSourceId = sourceId?.takeIf(String::isNotBlank)
        if (pendingSourceId != null) {
            _pendingSourceRefreshCounts.update { counts ->
                counts + (pendingSourceId to ((counts[pendingSourceId] ?: 0) + 1))
            }
        }
        scope.launch {
            try {
                if (GlobalTestExecution.isFetching()) {
                    onResult?.invoke(OfficialSubscriptionRefreshResult.BUSY)
                    return@launch
                }
                if (isTesting() || GlobalTestExecution.mutex.isLocked) {
                    onResult?.invoke(OfficialSubscriptionRefreshResult.BUSY)
                    return@launch
                }
                val result = subscriptionDataLoader.initializeWithResult(
                    session = session,
                    forceRefresh = true,
                    sourceId = sourceId,
                    forceSourceRefresh = true
                )
                onResult?.invoke(result)
            } finally {
                if (pendingSourceId != null) {
                    _pendingSourceRefreshCounts.update { counts ->
                        val count = counts[pendingSourceId] ?: return@update counts
                        if (count <= 1) {
                            counts - pendingSourceId
                        } else {
                            counts + (pendingSourceId to count - 1)
                        }
                    }
                }
            }
        }
    }

    /** 统一执行官方源初始化与刷新流程。 */
    suspend fun initialize(
        forceRefresh: Boolean,
        sourceId: String? = null,
        forceSourceRefresh: Boolean = false,
        session: BackendSessionRef? = requestSession()
    ): Boolean {
        if (session == null) return false
        return subscriptionDataLoader.initialize(
            session = session,
            forceRefresh = forceRefresh,
            sourceId = sourceId,
            forceSourceRefresh = forceSourceRefresh
        )
    }
}
