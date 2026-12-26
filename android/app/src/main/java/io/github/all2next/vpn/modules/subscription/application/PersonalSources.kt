package io.github.all2next.vpn.modules.subscription.application

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.PersonalSourceIconMode
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import android.content.Context
import io.github.all2next.vpn.modules.subscription.data.SubscriptionPreferences
import io.github.all2next.vpn.modules.subscription.data.PersonalSource
import io.github.all2next.vpn.modules.subscription.data.PersonalSourceStore
import android.util.Log

import io.github.all2next.vpn.modules.node.api.NodeSourceSelection
import io.github.all2next.vpn.modules.subscription.api.*
import io.github.all2next.vpn.modules.subscription.data.icon.PersonalSourceIconStore
import io.github.all2next.vpn.modules.subscription.data.icon.SubscriptionFaviconLoader
import io.github.all2next.vpn.modules.subscription.ParsedSubscription
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportService
import io.github.all2next.vpn.shared.tasks.GlobalTestExecution
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportUrl

internal class PersonalSources(
    private val context: Context,
    private val scope: CoroutineScope,
    private val selection: NodeSourceSelection,
    private val store: PersonalSourceStore,
    private val subscriptionImportService: SubscriptionImportService,
    private val nodeCompatibilityCheck: suspend (Node) -> Boolean,
    private val isAutoSelecting: StateFlow<Boolean>,
    private val activeConnectionNode: StateFlow<Node?>,
    private val preferences: SubscriptionPreferences
) : PersonalSourceActions {
    private val refreshCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val refreshingPersonalSourceCounts = refreshCounts.asStateFlow()
    private val writes = Mutex()
    override val userSubscriptionGroups = combine(
        store.summaries, preferences.autoRefreshOnStartupOverrides, preferences.duplicateSources
    ) { groups, overrides, keepDuplicates ->
        groups.map { (id, summary) ->
            summary.copy(autoRefreshOnStartup = overrides[id] == true, deduplicate = id !in keepDuplicates)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val tag = "PersonalSources"

    override fun createGroup(settings: GroupSettings, onResult: (GroupSaveResult) -> Unit) {
        scope.launch {
            val id = "group_" + UUID.randomUUID()
            val result = withContext(Dispatchers.IO) { save(id, settings, creating = true) }
            if (result == GroupSaveResult.SAVED) {
                fetchPersonalSourceIconForGroup(id)
                selection.chooseImportedSource(id)
            }
            onResult(result)
        }
    }

    override fun updateGroup(groupId: String, settings: GroupSettings, onResult: (GroupSaveResult) -> Unit) {
        scope.launch {
            onResult(withContext(Dispatchers.IO) { save(groupId, settings, creating = false) })
        }
    }

    override fun moveGroup(groupId: String, up: Boolean) {
        scope.launch(Dispatchers.IO) { store.move(groupId, up) }
    }

    private suspend fun save(id: String, settings: GroupSettings, creating: Boolean): GroupSaveResult {
        val old = if (creating) null else store.read(id) ?: return GroupSaveResult.NOT_FOUND
        val group = settings.prepare(id, old) ?: return GroupSaveResult.INVALID
        val options = settings.subscription
        val deduplicate = options?.deduplicate ?: true
        val parsed = if (group.subscriptionUrl != old?.subscriptionUrl) {
            download(group, deduplicate) ?: return GroupSaveResult.FETCH_FAILED
        } else null
        return writes.withLock {
            if (!creating && store.read(id) != old) return@withLock GroupSaveResult.NOT_FOUND
            when {
                parsed != null -> {
                    val updated = group.withMetadata(parsed)
                    val existing = if (creating) emptyList() else store.nodes(id)
                    val nodes = updated.refreshNodes(existing, parsed.nodes, deduplicate)
                    if (creating) store.create(updated, nodes)
                    else if (!store.replace(updated, nodes)) return@withLock GroupSaveResult.NOT_FOUND
                }
                creating -> store.create(group, emptyList())
                !store.updateNodeGroupMetadata(
                    id, group.name, group.subscriptionUrl, group.userAgentMode, group.customUserAgent
                ) -> return@withLock GroupSaveResult.NOT_FOUND
            }
            if (options != null) preferences.saveOptions(id, options.autoRefreshOnStartup, deduplicate)
            GroupSaveResult.SAVED
        }
    }

    override fun importNodes(
        groupId: String,
        input: String,
        onResult: (SubscriptionGroupNodeImportResult, Int) -> Unit
    ) {
        scope.launch {
            val parsed = subscriptionImportService.parseLocalNodes(input)
            if (parsed.isEmpty()) {
                onResult(SubscriptionGroupNodeImportResult.INVALID, 0)
                return@launch
            }
            val count = withContext(Dispatchers.IO) {
                writes.withLock {
                    val group = store.read(groupId)?.takeIf { groupId.isNotBlank() && it.subscriptionUrl.isNullOrBlank() }
                        ?: return@withLock null
                    val existing = store.nodes(groupId)
                    val offset = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
                    val nodes = group.appendNodes(existing, parsed, offset)
                    if (nodes.isNotEmpty()) store.append(groupId, nodes, offset)
                    nodes.size
                }
            }
            when (count) {
                null -> onResult(SubscriptionGroupNodeImportResult.NOT_FOUND, 0)
                0 -> onResult(SubscriptionGroupNodeImportResult.ALREADY_EXISTS, 0)
                else -> onResult(SubscriptionGroupNodeImportResult.IMPORTED, count)
            }
        }
    }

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
                onResult(saveEditedNode(existingNode.copy(name = normalizedName)))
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
            onResult(saveEditedNode(updatedNode))
        }
    }

    private suspend fun saveEditedNode(node: Node) = withContext(Dispatchers.IO) {
        writes.withLock {
            if (store.saveNode(node)) LocalGroupNodeEditResult.UPDATED else LocalGroupNodeEditResult.NOT_FOUND
        }
    }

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
                writes.withLock { store.deleteNode(groupId, nodeId) }
            }
            if (!deleted) {
                onResult(LocalGroupNodeDeleteResult.NOT_FOUND)
                return@launch
            }
            selection.clearRemovedNode(nodeId)
            onResult(LocalGroupNodeDeleteResult.DELETED)
        }
    }

    override fun refreshUserSubscriptionGroup(
        groupId: String,
        onResult: (SubscriptionGroupRefreshResult) -> Unit
    ) {
        updatePersonalSourceRefreshCount(groupId, increment = true)
        scope.launch {
            try {
                if (GlobalTestExecution.isFetching() || isAutoSelecting.value) {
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

    suspend fun refreshUserSubscriptionGroupsOnStartup(
        autoRefreshOverrides: Map<String, Boolean>
    ) {
        val groups = withContext(Dispatchers.IO) {
            store.readAll()
        }
        groups.forEach { group ->
            if (autoRefreshOverrides[group.id] == true && !group.subscriptionUrl.isNullOrBlank()) {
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
        if (group.subscriptionUrl.isNullOrBlank()) return SubscriptionGroupRefreshResult.INVALID
        val deduplicate = groupId !in preferences.duplicateSources.first()
        val parsed = download(group, deduplicate) ?: return SubscriptionGroupRefreshResult.FETCH_FAILED
        return withContext(Dispatchers.IO) {
            writes.withLock {
                val latest = store.read(groupId) ?: return@withLock SubscriptionGroupRefreshResult.NOT_FOUND
                if (latest != group || deduplicate != (groupId !in preferences.duplicateSources.first())) {
                    return@withLock SubscriptionGroupRefreshResult.BUSY
                }
                val nodes = group.refreshNodes(store.nodes(groupId), parsed.nodes, deduplicate)
                if (store.replace(group.withMetadata(parsed), nodes)) SubscriptionGroupRefreshResult.REFRESHED
                else SubscriptionGroupRefreshResult.NOT_FOUND
            }
        }
    }

    private suspend fun download(group: PersonalSource, deduplicate: Boolean): ParsedSubscription? {
        val urls = group.subscriptionUrl.orEmpty().lines().filter(String::isNotBlank).map {
            SubscriptionImportUrl.detect(it) ?: return null
        }
        return subscriptionImportService.download(
            urls, PersonalSourceUserAgentMode.fromStorage(group.userAgentMode), group.customUserAgent, deduplicate
        ).getOrNull()?.takeIf { it.nodes.isNotEmpty() }
    }

    override fun deleteSubscriptionGroup(groupId: String, onResult: (Boolean) -> Unit) {
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val selectedGroupId = selection.readStoredGroupId()
                val group = store.read(groupId)
                if (group == null) {
                    false
                } else {
                    writes.withLock {
                        store.delete(groupId)
                        preferences.removeOptions(groupId)
                    }
                    PersonalSourceIconStore.delete(context, group.localIconFile)
                    selection.clearRemovedPersonalSource(groupId, selectedGroupId)
                    true
                }
            }
            onResult(deleted)
        }
    }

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
