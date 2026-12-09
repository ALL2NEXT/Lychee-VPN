package io.github.all2next.vpn.modules.subscription.official

import io.github.all2next.vpn.modules.subscription.SubscriptionApi
import android.content.Context
import io.github.all2next.vpn.shared.tasks.GlobalTestExecution
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonParser
import io.github.all2next.vpn.modules.security.api.OfficialSecurityAssessment
import io.github.all2next.vpn.modules.security.api.OfficialSourceAccessDeniedException
import io.github.all2next.vpn.modules.security.api.assessOfficialSourceEnvironment
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import retrofit2.HttpException
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.modules.node.api.OfficialNodeInventory
import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.shared.model.BackendSessionRef
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.SubscriptionList
import io.github.all2next.vpn.shared.model.SubscriptionSource
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.modules.subscription.data.SubscriptionPreferences
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.modules.subscription.SubscriptionListParser
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import io.github.all2next.vpn.modules.subscription.backendClientUrl
import io.github.all2next.vpn.modules.subscription.subscriptionRequestDestination
import io.github.all2next.vpn.modules.subscription.subscriptionCacheScope
import io.github.all2next.vpn.modules.subscription.SubscriptionRequestDestination
import io.github.all2next.vpn.core.platform.network.NetworkUtils

/** Owns backend metadata and subscription persistence. */
internal class SubscriptionDataLoader(
    private val context: Context,
    private val preferences: SubscriptionPreferences,
    private val serviceRequestTimeoutMs: Flow<Long>,
    private val accountManager: AccountAccess,
    private val nodes: OfficialNodeInventory,
    private val activeNode: () -> Node?,
    private val onNodesPersisted: (List<Node>) -> Unit,
) {
    private val subscriptionParser = SubscriptionParser()
    private val subscriptionListParser = SubscriptionListParser()
    private val gson = Gson()

    private data class SubscriptionFetchResult(
        val nodes: List<Node>,
        val successfulSourceIds: Set<String>,
        val failedSourceIds: Set<String>,
    )

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val initializeMutex = Mutex()
    private var securityAccessDeniedForCurrentInitialization = false

    private val _fetchingSubscriptionSourceIds = MutableStateFlow<Set<String>>(emptySet())
    val fetchingSubscriptionSourceIds = _fetchingSubscriptionSourceIds.asStateFlow()

    private val _backendSettings = MutableStateFlow(BackendAppSettings())
    val backendSettings = _backendSettings.asStateFlow()

    var lastFetchedNodes: List<Node>? = null
        private set
    suspend fun loadCachedSubscriptionList(): SubscriptionList? {
        val session = accountManager.requestSession() ?: return null
        val cachedJson = preferences.subscriptionListJson(cacheScope(session)).first() ?: return null
        return withContext(Dispatchers.Default) {
            if (session !== accountManager.requestSession()) return@withContext null
            applyBackendConfig(cachedJson)
            subscriptionListParser.parse(cachedJson).getOrNull()
        }
    }

    suspend fun initialize(
        session: BackendSessionRef,
        forceRefresh: Boolean = false,
        sourceId: String? = null,
        forceSourceRefresh: Boolean = false
    ): Boolean {
        return initializeWithResult(session, forceRefresh, sourceId, forceSourceRefresh) ==
            OfficialSubscriptionRefreshResult.UPDATED
    }

    suspend fun initializeWithResult(
        session: BackendSessionRef,
        forceRefresh: Boolean = false,
        sourceId: String? = null,
        forceSourceRefresh: Boolean = false
    ): OfficialSubscriptionRefreshResult {
        if (accountManager.isOfflineMode()) {
            return OfficialSubscriptionRefreshResult.FAILED
        }
        return initializeMutex.withLock {
            if (!isCurrent(session)) return@withLock OfficialSubscriptionRefreshResult.FAILED
            _isLoading.value = true
            securityAccessDeniedForCurrentInitialization = false
            try {
                if (initializeInternal(session, forceRefresh, sourceId, forceSourceRefresh)) {
                    OfficialSubscriptionRefreshResult.UPDATED
                } else if (securityAccessDeniedForCurrentInitialization) {
                    OfficialSubscriptionRefreshResult.SECURITY_BLOCKED
                } else {
                    OfficialSubscriptionRefreshResult.FAILED
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun initializeInternal(
        session: BackendSessionRef,
        forceRefresh: Boolean = false,
        sourceId: String? = null,
        forceSourceRefresh: Boolean = false
    ): Boolean = coroutineScope {
        discardCacheForChangedAccount(session)
        val subscriptionList = fetchSubscriptionList(session, forceRefresh).getOrNull() ?: return@coroutineScope false
        if (!isCurrent(session)) return@coroutineScope false

        // 后台已经按账号、设备和版本筛选；客户端直接使用返回的可用列表。
        val accessibleSources = subscriptionList.sources
        val cacheScope = cacheScope(session)
        val serverSubscriptionVersions = subscriptionList.subscriptionVersions
        val accessibleSourceIds = accessibleSources.mapTo(mutableSetOf()) { it.id }
        val storedSubscriptionVersions = preferences.officialSubscriptionVersions(cacheScope)
        val localSubscriptionVersions = storedSubscriptionVersions?.filterKeys { it in accessibleSourceIds }
        if (storedSubscriptionVersions != null && localSubscriptionVersions != storedSubscriptionVersions) {
            preferences.setOfficialSubscriptionVersions(localSubscriptionVersions.orEmpty(), cacheScope)
        }
        if (accessibleSources.isEmpty()) {
            persistNodes(emptyList())
            preferences.setOfficialSubscriptionVersions(emptyMap(), cacheScope)
            return@coroutineScope true
        }

        val cachedNodes = nodes.readOfficialNodes()
        // 仅拉取版本变化的订阅，并在拉取成功后单独确认对应版本。
        val changedSubscriptionIds = if (localSubscriptionVersions == null) {
            accessibleSourceIds
        } else {
            accessibleSourceIds.filterTo(mutableSetOf()) { subscriptionId ->
                !localSubscriptionVersions.containsKey(subscriptionId) ||
                    localSubscriptionVersions[subscriptionId] !=
                    (serverSubscriptionVersions[subscriptionId] ?: 0L)
            }
        }
        val targetSources = when {
            forceSourceRefresh && sourceId.isNullOrBlank() -> accessibleSources
            forceSourceRefresh || !sourceId.isNullOrBlank() ->
                accessibleSources.filter { it.id == sourceId }
            else -> accessibleSources.filter { it.id in changedSubscriptionIds }
        }
        val cachedAccessibleNodes = cachedNodes.filter {
            it.subscriptionSourceId in accessibleSourceIds
        }
        // 即使本次下载失败，也不能把已被后台移除的线路继续留在缓存中。
        if (cachedAccessibleNodes.size != cachedNodes.size) persistNodes(cachedAccessibleNodes)
        if (targetSources.isEmpty()) {
            persistNodes(cachedAccessibleNodes)
            return@coroutineScope true
        }
        val fetched = fetchAndPersistNodes(
            session,
            subscriptionList.copy(sources = accessibleSources),
            sourcesToRefresh = targetSources,
            cachedNodes = cachedAccessibleNodes,
            subscriptionVersionsToApply = accessibleSourceIds.associateWith {
                serverSubscriptionVersions[it] ?: 0L
            },
            subscriptionVersionsScope = cacheScope,
        )
        fetched
    }

    private suspend fun fetchSubscriptionList(session: BackendSessionRef, forceRefresh: Boolean): Result<SubscriptionList> {
        return try {
            // 首次配置请求使用本机超时值，不能依赖本次响应下发的配置。
            val requestTimeoutMs = serviceRequestTimeoutMs.first()
            // 同步已登录设备，确保后台保存当前客户端版本和设备关联。
            accountManager.syncCurrentAccount(requestTimeoutMs, session).getOrThrow()
            check(isCurrent(session)) { "account_changed" }
            val scope = cacheScope(session)
            // 配置缓存只用于启动预览，实际刷新每次都获取后台最新的权限列表。
            val assessment = assessOfficialSourceEnvironment(context)
            val raw = withTimeout(requestTimeoutMs) {
                NetworkClient.service(SubscriptionApi::class.java)
                    .getBackendConfig(
                        backendClientUrl(session.backendUrl, forceRefresh),
                        session,
                        assessment.status,
                        gson.toJson(assessment.codes),
                    )
            }
            val parsed = withContext(Dispatchers.Default) { subscriptionListParser.parse(raw).getOrThrow() }
            check(isCurrent(session) && scope == cacheScope(session)) { "account_changed" }
            applyBackendConfig(raw)
            preferences.setSubscriptionList(raw, scope)
            Result.success(parsed)
        } catch (error: Exception) {
            if (error is CancellationException &&
                (error !is TimeoutCancellationException || !currentCoroutineContext().isActive)
            ) throw error
            val accessDenied = officialSourceAccessDenied(error)
            if (accessDenied != null) {
                securityAccessDeniedForCurrentInitialization = true
                Log.w(TAG, "Official source request was blocked by the security policy")
                Result.failure(accessDenied)
            } else {
                Log.e(TAG, "Failed to fetch subscription list", error)
                Result.failure(error)
            }
        }
    }

    private fun officialSourceAccessDenied(error: Throwable): OfficialSourceAccessDeniedException? {
        if (error is OfficialSourceAccessDeniedException) return error
        val response = (error as? HttpException)?.response() ?: return null
        val errorObject = runCatching {
            JsonParser.parseString(response.errorBody()?.string().orEmpty()).asJsonObject
        }.getOrNull() ?: return null
        val code = errorObject.get("error")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (code !in setOf("security_environment_blocked", "security_check_required", "device_banned")) return null
        val message = errorObject.get("message")?.takeIf { it.isJsonPrimitive }?.asString
            ?: "检测到设备环境异常，官方订阅获取已被安全策略拦截。"
        return OfficialSourceAccessDeniedException(code, message)
    }

    private fun cacheScope(session: BackendSessionRef): String = subscriptionCacheScope(
        session.backendUrl, accountManager.deviceId(),
        accountManager.currentAccount()?.takeIf { it.uid == session.uid }, BuildConfig.VERSION_NAME
    )

    private fun isCurrent(session: BackendSessionRef) = !accountManager.isOfflineMode() && session === accountManager.requestSession()

    private suspend fun discardCacheForChangedAccount(session: BackendSessionRef) {
        val previous = preferences.subscriptionListScope() ?: return
        if (!isCurrent(session) || previous.startsWith("${session.backendUrl}\n${accountManager.deviceId()}\n${session.uid}\n")) return
        preferences.clearSubscriptionList()
        _backendSettings.value = BackendAppSettings()
        persistNodes(emptyList())
    }

    private suspend fun persistNodes(nodes: List<Node>) {
        this.nodes.replaceOfficialNodes(nodes)
        lastFetchedNodes = nodes
        onNodesPersisted(nodes)
    }

    private fun applyBackendConfig(raw: String) {
        runCatching {
            val root = JsonParser.parseString(raw).asJsonObject
            _backendSettings.value = root.get("settings")
                ?.takeIf { !it.isJsonNull && it.isJsonObject }
                ?.let { gson.fromJson(it, BackendAppSettings::class.java) }
                ?: BackendAppSettings()
        }.onFailure { error ->
            Log.w(TAG, "Failed to parse backend settings", error)
        }
    }

    private suspend fun fetchNodesFromSubscriptions(
        session: BackendSessionRef,
        sources: List<SubscriptionSource>
    ): Result<SubscriptionFetchResult> = coroutineScope {
        val requestTimeoutMs = serviceRequestTimeoutMs.first()
        val results = sources.map { subscription ->
            async {
                val requestUrl = subscription.url
                val requestDestination = subscriptionRequestDestination(requestUrl, session.backendUrl)
                val securityAssessment = if (requestDestination == SubscriptionRequestDestination.OFFICIAL_BACKEND) {
                    assessOfficialSourceEnvironment(context)
                } else {
                    null
                }
                var result = subscriptionParser.fetchAndParseForDestination(
                    requestUrl,
                    requestDestination,
                    requestTimeoutMs,
                    userAgentMode = PersonalSourceUserAgentMode.AUTO,
                    session = session,
                    officialSecurityAssessment = securityAssessment,
                )
                if (result.isFailure && requestDestination == SubscriptionRequestDestination.THIRD_PARTY && isCurrent(session)) {
                    Log.w(
                        TAG,
                        "Subscription fetch failed, retrying: ${subscription.name}",
                        result.exceptionOrNull()
                    )
                    result = subscriptionParser.fetchAndParseForDestination(
                        requestUrl,
                        requestDestination,
                        requestTimeoutMs,
                        userAgentMode = PersonalSourceUserAgentMode.AUTO
                    )
                }
                subscription to result
            }
        }.awaitAll()

        val securityDenied = results.firstNotNullOfOrNull { (_, result) ->
            result.exceptionOrNull()?.let(::officialSourceAccessDenied)
        }
        if (securityDenied != null) return@coroutineScope Result.failure(securityDenied)

        withContext(Dispatchers.Default) {
            val mergedNodes = LinkedHashMap<String, Node>()
            var failedCount = 0
            var firstFailure: Throwable? = null
            val successfulSourceIds = mutableSetOf<String>()
            val failedSourceIds = mutableSetOf<String>()
            results.forEach { (subscription, result) ->
                if (result.isFailure) {
                    failedCount++
                    failedSourceIds += subscription.id
                    firstFailure = firstFailure ?: result.exceptionOrNull()
                    return@forEach
                }
                successfulSourceIds += subscription.id
                val refreshedAt = System.currentTimeMillis()
                result.getOrThrow().forEachIndexed { index, node ->
                    val scopedNodeId = "${subscription.id}:${node.id}"
                    val taggedNode = node.copy(
                        id = scopedNodeId,
                        source = NodeSource.SUBSCRIPTION,
                        subscriptionSourceId = subscription.id,
                        subscriptionSourceName = subscription.name,
                        subscriptionUpdatedAt = refreshedAt,
                        sortOrder = index
                    )
                    val existing = mergedNodes[scopedNodeId]
                    mergedNodes[scopedNodeId] = existing?.copy(
                        subscriptionSourceName = listOfNotNull(
                            existing.subscriptionSourceName,
                            subscription.name
                        ).distinct().joinToString("、")
                    ) ?: taggedNode
                }
            }
            if (successfulSourceIds.isEmpty()) {
                Result.failure(firstFailure ?: IllegalStateException("订阅列表未返回节点"))
            } else {
                if (failedCount > 0) {
                    Log.w(TAG, "$failedCount subscription source(s) failed; using successful sources")
                }
                Result.success(
                    SubscriptionFetchResult(
                        nodes = mergedNodes.values.toList(),
                        successfulSourceIds = successfulSourceIds,
                        failedSourceIds = failedSourceIds,
                    )
                )
            }
        }
    }

    private suspend fun fetchAndPersistNodes(
        session: BackendSessionRef,
        subscriptionList: SubscriptionList,
        sourcesToRefresh: List<SubscriptionSource> = subscriptionList.sources,
        cachedNodes: List<Node>,
        subscriptionVersionsToApply: Map<String, Long>,
        subscriptionVersionsScope: String,
    ): Boolean {
        if (GlobalTestExecution.mutex.isLocked) {
            return false
        }
        if (GlobalTestExecution.isFetching()) {
            return false
        }

        GlobalTestExecution.beginFetching("请求节点中")
        _fetchingSubscriptionSourceIds.value = sourcesToRefresh.mapTo(mutableSetOf()) { it.id }
        try {
            if (!NetworkUtils.isNetworkAvailable(context)) {
                return false
            }
            val result = fetchNodesFromSubscriptions(session, sourcesToRefresh)
            if (!isCurrent(session)) return false
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                val accessDenied = error?.let(::officialSourceAccessDenied)
                if (accessDenied != null) {
                    securityAccessDeniedForCurrentInitialization = true
                    Log.w(TAG, "Official subscription request was blocked by the security policy")
                    return false
                }
                if (cachedNodes.isNotEmpty()) {
                    Log.w(TAG, "Failed to refresh subscriptions; using cached nodes", error)
                    this.nodes.replaceOfficialNodes(cachedNodes)
                    lastFetchedNodes = cachedNodes
                    onNodesPersisted(cachedNodes)
                    return true
                }
                Log.e(TAG, "Failed to fetch nodes", error)
                return false
            }

            val fetchedResult = result.getOrThrow()
            val fetchedNodes = preserveNodeSortOrder(cachedNodes, fetchedResult.nodes)
            val refreshedSourceIds = sourcesToRefresh.mapTo(mutableSetOf()) { it.id }
            val retainedNodes = cachedNodes.filter { node ->
                node.subscriptionSourceId !in refreshedSourceIds ||
                    node.subscriptionSourceId in fetchedResult.failedSourceIds
            }
            val connectedNode = activeNode()?.takeIf { it.source == NodeSource.SUBSCRIPTION }
            val mergedFetchedNodes = (retainedNodes + fetchedNodes).distinctBy(Node::id)
            val nodesToPersist = if (connectedNode != null &&
                subscriptionList.sources.any { it.id == connectedNode.subscriptionSourceId } &&
                (connectedNode.subscriptionSourceId !in refreshedSourceIds ||
                    connectedNode.subscriptionSourceId in fetchedResult.failedSourceIds) &&
                fetchedNodes.none { it.id == connectedNode.id }
            ) {
                Log.w(TAG, "Retaining active node missing from refreshed subscription: ${connectedNode.id}")
                mergedFetchedNodes + connectedNode
            } else {
                mergedFetchedNodes
            }
            this.nodes.replaceOfficialNodes(nodesToPersist)
            lastFetchedNodes = nodesToPersist
            onNodesPersisted(nodesToPersist)
            val refreshedSubscriptionVersions = fetchedResult.successfulSourceIds.mapNotNull { subscriptionId ->
                subscriptionVersionsToApply[subscriptionId]?.let { subscriptionId to it }
            }.toMap()
            if (refreshedSubscriptionVersions.isNotEmpty()) {
                val currentVersions = preferences
                    .officialSubscriptionVersions(subscriptionVersionsScope)
                    .orEmpty()
                preferences.setOfficialSubscriptionVersions(
                    currentVersions + refreshedSubscriptionVersions,
                    subscriptionVersionsScope,
                )
            }
            Log.d(TAG, "Fetched ${fetchedNodes.size} nodes, persisted ${nodesToPersist.size}")
            return true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e(TAG, "Error fetching nodes", error)
            return false
        } finally {
            _fetchingSubscriptionSourceIds.value = emptySet()
            GlobalTestExecution.endFetching()
        }
    }

    /** 刷新订阅时保留手动调整过的顺序，新导入节点追加到末尾。 */
    private fun preserveNodeSortOrder(
        cachedNodes: List<Node>,
        fetchedNodes: List<Node>
    ): List<Node> {
        val cachedById = cachedNodes.associateBy(Node::id)
        val nextSortOrderBySource = cachedNodes
            .filter { it.source == NodeSource.SUBSCRIPTION }
            .groupBy(Node::subscriptionSourceId)
            .mapValues { (_, nodes) -> (nodes.maxOfOrNull(Node::sortOrder) ?: -1) + 1 }
            .toMutableMap()

        return fetchedNodes.map { node ->
            val existing = cachedById[node.id]
            if (existing != null) {
                node.copy(sortOrder = existing.sortOrder)
            } else {
                val sourceId = node.subscriptionSourceId
                val nextSortOrder = sourceId?.let(nextSortOrderBySource::get)
                if (sourceId == null || nextSortOrder == null) {
                    node
                } else {
                    nextSortOrderBySource[sourceId] = nextSortOrder + 1
                    node.copy(sortOrder = nextSortOrder)
                }
            }
        }
    }

    private companion object {
        const val TAG = "SubscriptionDataLoader"
    }
}
