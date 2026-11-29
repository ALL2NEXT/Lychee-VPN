package io.github.HanJason233.chimera.feature.subscription.official

import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.shared.tasks.GlobalTestExecution
import io.github.HanJason233.chimera.feature.subscription.official.SubscriptionDataLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class OfficialSubscriptionRefresh(
    private val scope: CoroutineScope,
    private val subscriptionDataLoader: SubscriptionDataLoader,
    private val isOfflineMode: () -> Boolean,
    private val isTesting: () -> Boolean,
    private val onMessage: (String) -> Unit
) {
    private val _pendingSourceRefreshCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val pendingSourceRefreshCounts = _pendingSourceRefreshCounts.asStateFlow()

    fun refresh(
        sourceId: String?,
        onResult: ((Boolean) -> Unit)?
    ) {
        val pendingSourceId = sourceId?.takeIf(String::isNotBlank)
        if (pendingSourceId != null) {
            _pendingSourceRefreshCounts.update { counts ->
                counts + (pendingSourceId to ((counts[pendingSourceId] ?: 0) + 1))
            }
        }
        scope.launch {
            try {
                if (GlobalTestExecution.isFetching()) {
                    onMessage(GlobalTestExecution.fetchingHint())
                    onResult?.invoke(false)
                    return@launch
                }
                if (isTesting() || GlobalTestExecution.mutex.isLocked) {
                    onMessage(GlobalTestExecution.busyHint())
                    onResult?.invoke(false)
                    return@launch
                }
                val fetchOk = initialize(
                    forceRefresh = true,
                    sourceId = sourceId,
                    forceSourceRefresh = true
                )
                onResult?.invoke(fetchOk)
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
        forceSourceRefresh: Boolean = false
    ): Boolean {
        if (isOfflineMode()) {
            onMessage("离线模式下不会连接 ${AppConfig.BRAND_NAME} 后台刷新线路")
            return false
        }
        return subscriptionDataLoader.initialize(
            forceRefresh = forceRefresh,
            sourceId = sourceId,
            forceSourceRefresh = forceSourceRefresh
        )
    }
}
