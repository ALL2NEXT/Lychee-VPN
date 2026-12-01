package io.github.all2next.vpn.modules.subscription.application

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupStorageType
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.PersonalSourceIconMode
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import android.content.Context
import io.github.all2next.vpn.modules.subscription.data.SubscriptionPreferences
import io.github.all2next.vpn.modules.subscription.data.PersonalSource
import io.github.all2next.vpn.modules.subscription.data.PersonalSourceStore
import android.net.Uri
import android.util.Log

import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.subscription.api.*
import io.github.all2next.vpn.modules.subscription.data.icon.PersonalSourceIconStore
import io.github.all2next.vpn.modules.subscription.data.icon.SubscriptionFaviconLoader
import io.github.all2next.vpn.modules.subscription.ParsedSubscription
import io.github.all2next.vpn.modules.subscription.importer.LocalSubscriptionContent
import io.github.all2next.vpn.modules.subscription.importer.ParsedSubscriptionPart
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportInput
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportService
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionInputDetector
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionTextNormalizer
import io.github.all2next.vpn.shared.tasks.GlobalTestExecution
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal class PersonalSources(
    private val context: Context,
    private val scope: CoroutineScope,
    private val selection: NodeSourceSelection,
    private val store: PersonalSourceStore,
    private val subscriptionImportService: SubscriptionImportService,
    private val nodeCompatibilityCheck: suspend (Node) -> Boolean,
    private val isTesting: StateFlow<Boolean>,
    private val activeConnectionNode: StateFlow<Node?>,
    preferences: SubscriptionPreferences
) : PersonalSourceActions {
    private val refreshCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val refreshingPersonalSourceCounts = refreshCounts.asStateFlow()
    override val userSubscriptionGroups = store.summaries
        .combine(preferences.autoRefreshOnStartupOverrides) { groups, overrides ->
            groups.map { (id, summary) ->
                summary.copy(autoRefreshOnStartup = overrides[id] ?: false)
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val tag = "PersonalSources"

    override fun createSubscriptionGroup(
        input: String?,
        onResult: (SubscriptionGroupCreateResult, Int, Int, Int) -> Unit
    ) {
        scope.launch {
            val normalizedInput = input?.trim().orEmpty()
            val importInput = SubscriptionInputDetector.detect(normalizedInput)
            var failedSourceCount = 0
            val hasMultipleRemoteInput = importInput is SubscriptionImportInput.MultipleRemoteSubscriptions ||
                importInput is SubscriptionImportInput.MixedSubscription
            // 澶氫釜杩滅▼璁㈤槄閫愭潯澶勭悊锛屽崟涓摼鎺ュけ璐ヤ笉闃绘柇鍏朵粬閾炬帴鍒涘缓銆?
            val parsedParts = if (hasMultipleRemoteInput) {
                val remoteUrls = when (importInput) {
                    is SubscriptionImportInput.MultipleRemoteSubscriptions -> importInput.urls
                    is SubscriptionImportInput.MixedSubscription -> importInput.urls
                    else -> emptyList()
                }
                val contentParts = if (importInput is SubscriptionImportInput.MixedSubscription) {
                    val contentPart = subscriptionImportService.parseFullSubscriptionContent(importInput.content)
                    if (contentPart.nodes.isEmpty()) {
                        // 鏈湴閰嶇疆鍙彁鍙栧彲鐢ㄨ妭鐐癸紝鍏朵綑鍐呭涓㈠純锛屼笉鍒涘缓绌虹殑鏈湴鏉ユ簮銆?
                        emptyList()
                    } else {
                        listOf(ParsedSubscriptionPart(null, contentPart, "瀵煎叆鍐呭"))
                    }
                } else {
                    emptyList()
                }
                val remoteParts = subscriptionImportService.fetchRemoteSubscriptionResults(remoteUrls)
                    .mapIndexedNotNull { index, result ->
                        val parsed = result.getOrNull()
                        if (parsed == null || parsed.nodes.isEmpty()) {
                            failedSourceCount++
                            Log.e(
                                tag,
                                "Unable to import remote subscription #${index + 1}",
                                result.exceptionOrNull()
                            )
                            null
                        } else {
                            val groupLabel = if (importInput is SubscriptionImportInput.MixedSubscription) {
                                "杩滅▼ ${index + 1}"
                            } else {
                                null
                            }
                            ParsedSubscriptionPart(remoteUrls[index], parsed, groupLabel)
                        }
                    }
                contentParts + remoteParts
            } else {
                val parsedSubscriptions = subscriptionImportService.parseSubscriptionInput(importInput)
                if (parsedSubscriptions.isFailure) {
                    Log.e(
                        tag,
                        "Unable to fetch user subscription group",
                        parsedSubscriptions.exceptionOrNull()
                    )
                    onResult(SubscriptionGroupCreateResult.FETCH_FAILED, 0, 0, 1)
                    return@launch
                }
                parsedSubscriptions.getOrThrow()
            }.ifEmpty {
                listOf(ParsedSubscriptionPart(null, ParsedSubscription(emptyList())))
            }

            if (
                hasMultipleRemoteInput &&
                parsedParts.all { it.subscription.nodes.isEmpty() }
            ) {
                onResult(
                    SubscriptionGroupCreateResult.FETCH_FAILED,
                    0,
                    0,
                    failedSourceCount
                )
                return@launch
            }

            // 璁㈤槄瀵煎叆涓嶅簲渚濊禆褰撳墠閫変腑鐨勬牳蹇冦€?
            // 淇濈暀鍘熷 URI锛岀瓑瀹為檯鍑嗗鏍稿績浼氳瘽鏃跺啀鏍￠獙鍏煎鎬с€?
            if (normalizedInput.isNotBlank() && parsedParts.any { it.subscription.nodes.isEmpty() }) {
                onResult(SubscriptionGroupCreateResult.INVALID, 0, 0, failedSourceCount)
                return@launch
            }

            data class PreparedGroup(
                val group: PersonalSource,
                val nodes: List<Node>
            )

            val preparedGroups = parsedParts.map { part ->
                val groupId = "group_${UUID.randomUUID()}"
                val groupName = subscriptionGroupName(part)
                val parsed = part.subscription
                val createdAt = System.currentTimeMillis()
                val group = PersonalSource(
                    id = groupId,
                    name = groupName,
                    type = NodeGroupStorageType.SUBSCRIPTION.name,
                    subscriptionUrl = part.url,
                    subscriptionUploadBytes = parsed.userInfo?.uploadBytes,
                    subscriptionDownloadBytes = parsed.userInfo?.downloadBytes,
                    subscriptionTotalBytes = parsed.userInfo?.totalBytes,
                    subscriptionExpireAt = parsed.userInfo?.expireAtMillis,
                    subscriptionUpdatedAt = createdAt,
                    createdAt = createdAt
                )
                val localNodes = parsed.nodes
                    .distinctBy(Node::getRawLinkPlain)
                    .mapIndexed { index, node ->
                        node.copy(
                            id = "${groupId}_$index",
                            source = NodeSource.LOCAL_GROUP,
                            subscriptionSourceId = groupId,
                            subscriptionSourceName = groupName,
                            latency = -1,
                            tcpingLatency = -1,
                            urlTestLatency = -1,
                            isAvailable = true,
                            lastTestedAt = 0L,
                            downloadMbps = 0f,
                            uploadMbps = 0f
                        )
                    }
                PreparedGroup(group, localNodes)
            }

            withContext(Dispatchers.IO) {
                preparedGroups.forEach { prepared ->
                    store.create(prepared.group, prepared.nodes)
                }
            }
            preparedGroups.forEach { prepared ->
                fetchPersonalSourceIconForGroup(prepared.group.id)
            }
            selection.chooseImportedSource(preparedGroups.first().group.id)
            val totalImportedNodes = preparedGroups.sumOf { it.nodes.size }
            val result = if (failedSourceCount > 0) {
                SubscriptionGroupCreateResult.PARTIAL_CREATED
            } else if (preparedGroups.size > 1) {
                SubscriptionGroupCreateResult.MULTIPLE_CREATED
            } else {
                SubscriptionGroupCreateResult.CREATED
            }
            onResult(result, totalImportedNodes, preparedGroups.size, failedSourceCount)
        }
    }

    private fun subscriptionGroupName(part: ParsedSubscriptionPart): String =
        part.subscription.name?.trim()?.takeIf(String::isNotEmpty)
            ?: part.url?.let { url ->
                Uri.parse(url).host
                    ?.removePrefix("www.")
                    ?.takeIf(String::isNotEmpty)
            }
            ?: part.groupLabel?.trim()?.takeIf(String::isNotEmpty)
            ?: if (part.subscription.nodes.isEmpty()) "新建私人源" else "导入内容"

    /** 灏嗚妭鐐?URI 杩藉姞鍒版湰鍦拌闃呯粍锛屼繚鐣欑粍鍐呭凡鏈夎妭鐐广€?*/
    override fun importNodeUrisIntoSubscriptionGroup(
        groupId: String,
        input: String,
        onResult: (SubscriptionGroupNodeImportResult, Int) -> Unit
    ) {
        scope.launch {
            val normalizedInput = input.trim()
            if (normalizedInput.isBlank()) {
                onResult(SubscriptionGroupNodeImportResult.INVALID, 0)
                return@launch
            }

            val group = withContext(Dispatchers.IO) {
                store.read(groupId)
            }
            if (group == null || group.type !in setOf(
                    NodeGroupStorageType.IMPORTED.name,
                    NodeGroupStorageType.SUBSCRIPTION.name
                )
            ) {
                onResult(SubscriptionGroupNodeImportResult.NOT_FOUND, 0)
                return@launch
            }

            val nodeUris = SubscriptionTextNormalizer.nodeUrisOnly(normalizedInput)
            if (nodeUris.isNullOrEmpty()) {
                onResult(SubscriptionGroupNodeImportResult.INVALID, 0)
                return@launch
            }

            val parsedSubscriptions = subscriptionImportService.parseSubscriptionInput(
                SubscriptionImportInput.FullContent(LocalSubscriptionContent(nodeUris))
            )
            if (parsedSubscriptions.isFailure) {
                Log.e(
                    tag,
                    "Unable to parse node URIs into local subscription group",
                    parsedSubscriptions.exceptionOrNull()
                )
                onResult(SubscriptionGroupNodeImportResult.INVALID, 0)
                return@launch
            }

            // 鍗充娇褰撳墠鏍稿績鏃犳硶澶勭悊鍖呭惈 ECH 鎴栬瘉涔﹀瓧娈电殑 URI锛屼篃瑕佷繚鐣欒闃呰妭鐐广€?
            val nodesToImport = parsedSubscriptions.getOrThrow().flatMap { it.subscription.nodes }
            if (nodesToImport.isEmpty()) {
                onResult(SubscriptionGroupNodeImportResult.INVALID, 0)
                return@launch
            }

            val existingNodes = withContext(Dispatchers.IO) {
                store.nodes(groupId)
            }
            val existingRawLinks = existingNodes.map(Node::getRawLinkPlain).toSet()
            val nodesToAdd = nodesToImport
                .distinctBy(Node::getRawLinkPlain)
                .filterNot { it.getRawLinkPlain() in existingRawLinks }
            if (nodesToAdd.isEmpty()) {
                onResult(SubscriptionGroupNodeImportResult.ALREADY_EXISTS, 0)
                return@launch
            }

            val localNodes = nodesToAdd.mapIndexed { index, node ->
                node.copy(
                    id = "${groupId}_${UUID.randomUUID()}",
                    source = NodeSource.LOCAL_GROUP,
                    subscriptionSourceId = groupId,
                    subscriptionSourceName = group.name,
                    latency = -1,
                    tcpingLatency = -1,
                    urlTestLatency = -1,
                    isAvailable = true,
                    lastTestedAt = 0L,
                    sortOrder = existingNodes.size + index,
                    downloadMbps = 0f,
                    uploadMbps = 0f
                )
            }

            withContext(Dispatchers.IO) {
                store.append(groupId, localNodes, existingNodes.size)
            }
            onResult(SubscriptionGroupNodeImportResult.IMPORTED, localNodes.size)
        }
    }

    /** 鏇存柊鏈湴璁㈤槄缁勪腑鐨勫崟涓妭鐐癸紝淇濈暀鑺傜偣 ID 鍜岀粍鍐呮帓搴忋€?*/
    override fun updateLocalGroupNode(
        groupId: String,
        nodeId: String,
        name: String,
        rawLink: String,
        onResult: (LocalGroupNodeEditResult) -> Unit
    ) {
        scope.launch {
            val normalizedName = name.trim()
            if (normalizedName.isBlank()) {
                onResult(LocalGroupNodeEditResult.INVALID)
                return@launch
            }

            val group = withContext(Dispatchers.IO) {
                store.read(groupId)
            } ?: run {
                onResult(LocalGroupNodeEditResult.NOT_FOUND)
                return@launch
            }
            val existingNode = withContext(Dispatchers.IO) {
                store.nodes(groupId).firstOrNull { it.id == nodeId }
            } ?: run {
                onResult(LocalGroupNodeEditResult.NOT_FOUND)
                return@launch
            }

            val normalizedLink = rawLink.trim()
            if (normalizedLink.isBlank() || normalizedLink == existingNode.rawLink) {
                withContext(Dispatchers.IO) {
                    store.saveNode(existingNode.copy(name = normalizedName))
                }
                onResult(LocalGroupNodeEditResult.UPDATED)
                return@launch
            }

            val parsedNode = withContext(Dispatchers.Default) {
                subscriptionImportService.parseSingleNode(normalizedLink)
            } ?: run {
                onResult(LocalGroupNodeEditResult.INVALID)
                return@launch
            }
            if (!withContext(Dispatchers.IO) { nodeCompatibilityCheck(parsedNode) }) {
                onResult(LocalGroupNodeEditResult.INVALID)
                return@launch
            }

            val updatedNode = parsedNode.copy(
                id = existingNode.id,
                name = normalizedName,
                subscriptionSourceId = groupId,
                subscriptionSourceName = group.name,
                source = NodeSource.LOCAL_GROUP,
                latency = -1,
                tcpingLatency = -1,
                urlTestLatency = -1,
                isAvailable = true,
                lastTestedAt = 0L,
                sortOrder = existingNode.sortOrder,
                downloadMbps = 0f,
                uploadMbps = 0f
            )
            withContext(Dispatchers.IO) {
                store.saveNode(updatedNode)
            }
            onResult(LocalGroupNodeEditResult.UPDATED)
        }
    }

    /** 浠庢湰鍦拌闃呯粍绉婚櫎涓€涓妭鐐癸紱褰撳墠姝ｅ湪浣跨敤鐨勮妭鐐逛笉鑳藉垹闄ゃ€?*/
    override fun deleteLocalGroupNode(
        groupId: String,
        nodeId: String,
        onResult: (LocalGroupNodeDeleteResult) -> Unit
    ) {
        scope.launch {
            if (activeConnectionNode.value?.id == nodeId) {
                onResult(LocalGroupNodeDeleteResult.IN_USE)
                return@launch
            }

            val deleted = withContext(Dispatchers.IO) {
                store.deleteNode(groupId, nodeId)
            }
            if (!deleted) {
                onResult(LocalGroupNodeDeleteResult.NOT_FOUND)
                return@launch
            }
            selection.clearRemovedNode(nodeId)
            onResult(LocalGroupNodeDeleteResult.DELETED)
        }
    }

    /** 删除本地订阅列表中的节点；下次刷新时源仍包含该节点则会重新导入。 */
    /** 鏇存柊鏈湴璁㈤槄缁勫悕绉板強鍙€夎闃呭唴瀹广€傝緭鍏ラ摼鎺ュ彉鍖栨椂浼氶噸鏂板鍏ョ粍鍐呰妭鐐广€?*/
    override fun updateSubscriptionGroup(
        groupId: String,
        name: String,
        input: String?,
        userAgentMode: PersonalSourceUserAgentMode,
        customUserAgent: String?,
        onResult: (SubscriptionGroupEditResult, Int) -> Unit
    ) {
        scope.launch {
            val normalizedName = name.trim()
            if (normalizedName.isBlank()) {
                onResult(SubscriptionGroupEditResult.INVALID, 0)
                return@launch
            }
            val normalizedCustomUserAgent = customUserAgent?.trim()
                ?.takeIf(String::isNotBlank)
                ?.takeIf { userAgentMode == PersonalSourceUserAgentMode.CUSTOM }
            if (userAgentMode == PersonalSourceUserAgentMode.CUSTOM &&
                normalizedCustomUserAgent == null
            ) {
                onResult(SubscriptionGroupEditResult.INVALID, 0)
                return@launch
            }

            val existingGroup = withContext(Dispatchers.IO) {
                store.read(groupId)
            }
            if (existingGroup == null) {
                onResult(SubscriptionGroupEditResult.NOT_FOUND, 0)
                return@launch
            }

            val normalizedInput = input?.trim().orEmpty()
            val currentUrl = existingGroup.subscriptionUrl.orEmpty()
            if (normalizedInput.isBlank() || normalizedInput == currentUrl) {
                val updated = withContext(Dispatchers.IO) {
                    store.updateNodeGroupMetadata(
                        groupId = groupId,
                        name = normalizedName,
                        subscriptionUrl = existingGroup.subscriptionUrl,
                        userAgentMode = userAgentMode.name,
                        customUserAgent = normalizedCustomUserAgent
                    )
                }
                onResult(
                    if (updated) SubscriptionGroupEditResult.UPDATED
                    else SubscriptionGroupEditResult.NOT_FOUND,
                    0
                )
                return@launch
            }

            val importInput = SubscriptionInputDetector.detect(normalizedInput)
            val parsedSubscriptions = subscriptionImportService.parseSubscriptionInput(
                importInput,
                userAgentMode,
                normalizedCustomUserAgent
            )
            if (parsedSubscriptions.isFailure) {
                Log.e(
                    tag,
                    "Unable to fetch updated user subscription group",
                    parsedSubscriptions.exceptionOrNull()
                )
                onResult(SubscriptionGroupEditResult.FETCH_FAILED, 0)
                return@launch
            }
            val parsedParts = parsedSubscriptions.getOrThrow()
            val parsed = ParsedSubscription(
                nodes = parsedParts.flatMap { it.subscription.nodes },
                userInfo = parsedParts.singleOrNull()?.subscription?.userInfo
            )
            val subscriptionUrl = parsedParts.mapNotNull { it.url }.joinToString("\n").ifBlank { null }

            val importedNodes = parsed.nodes
            if (importedNodes.isEmpty()) {
                onResult(SubscriptionGroupEditResult.INVALID, 0)
                return@launch
            }

            val localNodes = importedNodes
                .distinctBy(Node::getRawLinkPlain)
                .mapIndexed { index, node ->
                    node.copy(
                        id = "${groupId}_$index",
                        source = NodeSource.LOCAL_GROUP,
                        subscriptionSourceId = groupId,
                        subscriptionSourceName = normalizedName,
                        latency = -1,
                        tcpingLatency = -1,
                        urlTestLatency = -1,
                        isAvailable = true,
                        lastTestedAt = 0L,
                        downloadMbps = 0f,
                        uploadMbps = 0f
                    )
                }
            val updated = withContext(Dispatchers.IO) {
                store.replace(
                    existingGroup.copy(
                        name = normalizedName,
                        subscriptionUrl = subscriptionUrl,
                        userAgentMode = userAgentMode.name,
                        customUserAgent = normalizedCustomUserAgent,
                        subscriptionUploadBytes = parsed.userInfo?.uploadBytes,
                        subscriptionDownloadBytes = parsed.userInfo?.downloadBytes,
                        subscriptionTotalBytes = parsed.userInfo?.totalBytes,
                        subscriptionExpireAt = parsed.userInfo?.expireAtMillis,
                        subscriptionUpdatedAt = System.currentTimeMillis()
                    ),
                    localNodes
                )
            }
            onResult(
                if (updated) SubscriptionGroupEditResult.UPDATED
                else SubscriptionGroupEditResult.NOT_FOUND,
                localNodes.size
            )
        }
    }

    /** 绔嬪嵆閲嶆柊鑾峰彇甯﹁闃呴摼鎺ョ殑鏈湴鍒嗙粍锛屽苟鏇挎崲缁勫唴鑺傜偣銆?*/
    override fun refreshUserSubscriptionGroup(
        groupId: String,
        onResult: (SubscriptionGroupRefreshResult) -> Unit
    ) {
        updatePersonalSourceRefreshCount(groupId, increment = true)
        scope.launch {
            try {
                if (
                    GlobalTestExecution.isFetching() ||
                    isTesting.value ||
                    GlobalTestExecution.mutex.isLocked
                ) {
                    onResult(SubscriptionGroupRefreshResult.BUSY)
                    return@launch
                }

                onResult(refreshUserSubscriptionGroupInternal(groupId))
            } finally {
                updatePersonalSourceRefreshCount(groupId, increment = false)
            }
        }
    }

    private fun updatePersonalSourceRefreshCount(groupId: String, increment: Boolean) {
        refreshCounts.update { counts ->
            val count = counts[groupId] ?: 0
            if (increment) {
                counts + (groupId to count + 1)
            } else if (count <= 1) {
                counts - groupId
            } else {
                counts + (groupId to count - 1)
            }
        }
    }

    private suspend fun <T> withPersonalSourceRefreshing(
        groupId: String,
        action: suspend () -> T
    ): T {
        updatePersonalSourceRefreshCount(groupId, increment = true)
        return try {
            action()
        } finally {
            updatePersonalSourceRefreshCount(groupId, increment = false)
        }
    }

    /** 鍐峰惎鍔ㄦ椂椤哄簭鏇存柊鍚敤浜嗚嚜鍔ㄦ洿鏂扮殑杩滅▼绉佷汉婧愩€?*/
    suspend fun refreshUserSubscriptionGroupsOnStartup(
        autoRefreshOverrides: Map<String, Boolean>
    ) {
        val groups = withContext(Dispatchers.IO) {
            store.readAll()
        }
        groups.forEach { group ->
            val importInput = SubscriptionInputDetector.detect(group.subscriptionUrl.orEmpty())
            if (
                autoRefreshOverrides[group.id] == true &&
                    (importInput is SubscriptionImportInput.RemoteSubscription ||
                        importInput is SubscriptionImportInput.MultipleRemoteSubscriptions)
            ) {
                when (withPersonalSourceRefreshing(group.id) {
                    refreshUserSubscriptionGroupInternal(group.id)
                }) {
                    SubscriptionGroupRefreshResult.REFRESHED -> Unit
                    else -> Log.w(tag, "Unable to refresh personal subscription group on startup: ${group.id}")
                }
            }
        }
    }

    private suspend fun refreshUserSubscriptionGroupInternal(
        groupId: String
    ): SubscriptionGroupRefreshResult {
        val group = withContext(Dispatchers.IO) {
            store.read(groupId)
        } ?: return SubscriptionGroupRefreshResult.NOT_FOUND
        if (group.type !in setOf(
                NodeGroupStorageType.IMPORTED.name,
                NodeGroupStorageType.SUBSCRIPTION.name
            )
        ) {
            return SubscriptionGroupRefreshResult.NOT_FOUND
        }

        val importInput = SubscriptionInputDetector.detect(group.subscriptionUrl.orEmpty())
        if (
            importInput !is SubscriptionImportInput.RemoteSubscription &&
            importInput !is SubscriptionImportInput.MultipleRemoteSubscriptions
        ) {
            return SubscriptionGroupRefreshResult.INVALID
        }
        val parsedSubscriptions = subscriptionImportService.parseSubscriptionInput(
            importInput,
            PersonalSourceUserAgentMode.fromStorage(group.userAgentMode),
            group.customUserAgent
        )
        if (parsedSubscriptions.isFailure) {
            Log.e(
                tag,
                "Unable to refresh user subscription group",
                parsedSubscriptions.exceptionOrNull()
            )
            return SubscriptionGroupRefreshResult.FETCH_FAILED
        }
        val parsedParts = parsedSubscriptions.getOrThrow()
        val parsed = ParsedSubscription(
            nodes = parsedParts.flatMap { it.subscription.nodes },
            userInfo = parsedParts.singleOrNull()?.subscription?.userInfo
        )
        val subscriptionUrl = parsedParts.mapNotNull { it.url }.joinToString("\n")

        val importedNodes = parsed.nodes.distinctBy(Node::getRawLinkPlain)
        if (importedNodes.isEmpty()) {
            return SubscriptionGroupRefreshResult.INVALID
        }

        val localNodes = importedNodes.mapIndexed { index, node ->
            node.copy(
                id = "${groupId}_$index",
                source = NodeSource.LOCAL_GROUP,
                subscriptionSourceId = groupId,
                subscriptionSourceName = group.name,
                latency = -1,
                tcpingLatency = -1,
                urlTestLatency = -1,
                isAvailable = true,
                lastTestedAt = 0L,
                sortOrder = index,
                downloadMbps = 0f,
                uploadMbps = 0f
            )
        }
        val refreshed = withContext(Dispatchers.IO) {
            store.replace(
                group.copy(
                    subscriptionUrl = subscriptionUrl,
                    subscriptionUploadBytes = parsed.userInfo?.uploadBytes,
                    subscriptionDownloadBytes = parsed.userInfo?.downloadBytes,
                    subscriptionTotalBytes = parsed.userInfo?.totalBytes,
                    subscriptionExpireAt = parsed.userInfo?.expireAtMillis,
                    subscriptionUpdatedAt = System.currentTimeMillis()
                ),
                localNodes
            )
        }
        return if (refreshed) {
            SubscriptionGroupRefreshResult.REFRESHED
        } else {
            SubscriptionGroupRefreshResult.NOT_FOUND
        }
    }

    /** 鍒犻櫎鏈湴璁㈤槄缁勫強鍏惰妭鐐广€?*/
    override fun deleteSubscriptionGroup(groupId: String, onResult: (Boolean) -> Unit) {
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val selectedGroupId = selection.readStoredGroupId()
                val group = store.read(groupId)
                if (group == null) {
                    false
                } else {
                    store.delete(groupId)
                    PersonalSourceIconStore.delete(context, group.localIconFile)
                    selection.clearRemovedPersonalSource(groupId, selectedGroupId)
                    true
                }
            }
            onResult(deleted)
        }
    }

    /** 淇濆瓨绉佷汉婧愬崱鐗囧浘鏍囨潵婧愬強鍙€夎繙绋嬮摼鎺?鏈湴鍥剧墖銆?*/
    override fun updatePersonalSourceIcon(
        groupId: String,
        iconMode: String,
        customIconUrl: String?,
        localIconFile: String?,
        onResult: (Boolean) -> Unit
    ) {
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                store.updateNodeGroupIcon(
                    groupId = groupId,
                    iconMode = iconMode,
                    customIconUrl = customIconUrl,
                    localIconFile = localIconFile
                ) > 0
            }
            if (updated) fetchPersonalSourceIconForGroup(groupId)
            onResult(updated)
        }
    }

    private fun fetchPersonalSourceIconForGroup(groupId: String) {
        scope.launch(Dispatchers.IO) {
            val group = store.read(groupId) ?: return@launch
            val iconUrl = when (PersonalSourceIconMode.fromStorage(group.iconMode)) {
                PersonalSourceIconMode.AUTO_REMOTE ->
                    SubscriptionFaviconLoader.faviconUrl(group.subscriptionUrl)
                PersonalSourceIconMode.CUSTOM_REMOTE ->
                    SubscriptionFaviconLoader.customImageUrl(group.customIconUrl)
                PersonalSourceIconMode.DEFAULT,
                PersonalSourceIconMode.LOCAL -> null
            } ?: return@launch

            SubscriptionFaviconLoader.fetchAndCache(
                context.applicationContext,
                iconUrl
            )
        }
    }
}
