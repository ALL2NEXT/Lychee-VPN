package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupRefreshResult
import io.github.all2next.vpn.modules.subscription.api.GroupSettings
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSettings
import io.github.all2next.vpn.modules.subscription.api.GroupSaveResult
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.PersonalSourceIconMode
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import io.github.all2next.vpn.modules.subscription.data.icon.SubscriptionFaviconLoader
import io.github.all2next.vpn.modules.subscription.data.icon.PersonalSourceIconStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SubscriptionGroupSelectionDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onSubscriptionSelected: (SubscriptionGroup) -> Unit,
    onViewSubscriptionDetails: (SubscriptionGroup) -> Unit,
    onUserGroupSelected: (NodeGroupSummary) -> Unit,
    onViewUserGroupDetails: (NodeGroupSummary) -> Unit,
    onImport: (NodeGroupSummary) -> Unit,
    onDeleteSubscriptionGroup: (String, (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val subscriptionGroups by screenState.subscriptionGroups.collectAsStateWithLifecycle()
    val userGroups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    val allWarehouseNodes by screenState.allWarehouseNodes.collectAsStateWithLifecycle()
    val selectedNodeGroupId by screenState.selectedNodeGroupId.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val refreshingSourceIds by screenState.refreshingWarehouseGroupIds
        .collectAsStateWithLifecycle()
    val nodeCounts = allWarehouseNodes
        .asSequence()
        .filter { it.source == NodeSource.SUBSCRIPTION }
        .mapNotNull(Node::subscriptionSourceId)
        .groupingBy { it }
        .eachCount()
    val personalNodeCounts = allWarehouseNodes
        .asSequence()
        .filter { it.source == NodeSource.LOCAL_GROUP }
        .mapNotNull(Node::subscriptionSourceId)
        .groupingBy { it }
        .eachCount()

    SubscriptionGroupSelectionScreen(
        subscriptionGroups = subscriptionGroups,
        refreshingSourceIds = refreshingSourceIds,
        userGroups = userGroups,
        selectedNodeGroupId = selectedNodeGroupId,
        nodeCounts = nodeCounts,
        personalNodeCounts = personalNodeCounts,
        isLoading = isLoading,
        onSubscriptionSelected = onSubscriptionSelected,
        onViewSubscriptionDetails = onViewSubscriptionDetails,
        onUserGroupSelected = onUserGroupSelected,
        onViewUserGroupDetails = onViewUserGroupDetails,
        onImport = onImport,
        onCreate = screenState::createGroup,
        onUpdate = screenState::updateGroup,
        onMove = screenState::moveGroup,
        onUpdateUserGroupIcon = screenState::updatePersonalSourceIcon,
        onDeleteSubscriptionGroup = onDeleteSubscriptionGroup,
        onRefreshOfficialSubscription = { sourceId, onResult ->
            screenState.refreshOfficialSubscription(sourceId, onResult)
        },
        onRefreshUserGroup = { groupId, onResult ->
            screenState.refreshUserSubscriptionGroup(groupId, onResult)
        },
        onDeleteOfficialSubscription = { sourceId, onResult ->
            screenState.deleteOfficialSubscription(sourceId, onResult)
        },
        onBack = onBack,
        bottomContentPadding = bottomContentPadding,
        reselectEvents = reselectEvents
    )
}

@Composable
private fun SubscriptionGroupSelectionScreen(
    subscriptionGroups: List<SubscriptionGroup>,
    refreshingSourceIds: Set<String>,
    userGroups: List<NodeGroupSummary>,
    selectedNodeGroupId: String?,
    nodeCounts: Map<String, Int>,
    personalNodeCounts: Map<String, Int>,
    isLoading: Boolean,
    reselectEvents: Flow<Unit>,
    onSubscriptionSelected: (SubscriptionGroup) -> Unit,
    onViewSubscriptionDetails: (SubscriptionGroup) -> Unit,
    onUserGroupSelected: (NodeGroupSummary) -> Unit,
    onViewUserGroupDetails: (NodeGroupSummary) -> Unit,
    onImport: (NodeGroupSummary) -> Unit,
    onCreate: (GroupSettings, (GroupSaveResult) -> Unit) -> Unit,
    onUpdate: (String, GroupSettings, (GroupSaveResult) -> Unit) -> Unit,
    onMove: (String, Boolean) -> Unit,
    onUpdateUserGroupIcon: (String, String, String?, String?, (Boolean) -> Unit) -> Unit,
    onDeleteSubscriptionGroup: (String, (Boolean) -> Unit) -> Unit,
    onRefreshOfficialSubscription: (String, (OfficialSubscriptionRefreshResult) -> Unit) -> Unit,
    onRefreshUserGroup: (String, (SubscriptionGroupRefreshResult) -> Unit) -> Unit,
    onDeleteOfficialSubscription: (String, (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp
) {
    val groupListState = rememberLazyListState()
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { groupListState.animateScrollToItem(0) }
    }
    val context = LocalContext.current
    var groupName by rememberSaveable { mutableStateOf("") }
    var subscriptionInput by rememberSaveable { mutableStateOf("") }
    var isSubmitting by rememberSaveable { mutableStateOf(false) }
    var editDialogVisible by rememberSaveable { mutableStateOf(false) }
    var deleteDialogVisible by rememberSaveable { mutableStateOf(false) }
    var editingGroupId by rememberSaveable { mutableStateOf("") }
    var deletingOfficialSubscription by rememberSaveable { mutableStateOf(false) }
    var officialGroupsExpanded by rememberSaveable { mutableStateOf(true) }
    var personalGroupsExpanded by rememberSaveable { mutableStateOf(true) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedSearchQuery = searchQuery.trim()
    val visibleSubscriptionGroups = remember(subscriptionGroups, normalizedSearchQuery) {
        if (normalizedSearchQuery.isEmpty()) subscriptionGroups else subscriptionGroups.filter { group ->
            group.name.contains(normalizedSearchQuery, ignoreCase = true) ||
                group.sourceId.contains(normalizedSearchQuery, ignoreCase = true)
        }
    }
    val visibleUserGroups = remember(userGroups, normalizedSearchQuery) {
        if (normalizedSearchQuery.isEmpty()) userGroups else userGroups.filter { group ->
            group.name.contains(normalizedSearchQuery, ignoreCase = true) ||
                group.id.contains(normalizedSearchQuery, ignoreCase = true)
        }
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    var remote by rememberSaveable { mutableStateOf(false) }
    var deduplicate by rememberSaveable { mutableStateOf(true) }
    val editingUserGroup = userGroups.firstOrNull { it.id == NodeGroupKey.Imported(editingGroupId).value }
    var editingAutoRefreshOnStartup by rememberSaveable { mutableStateOf(false) }
    var editingIconMode by rememberSaveable { mutableStateOf(PersonalSourceIconMode.AUTO_REMOTE.name) }
    var editingCustomIconUrl by rememberSaveable { mutableStateOf("") }
    var editingUserAgentMode by rememberSaveable {
        mutableStateOf(PersonalSourceUserAgentMode.AUTO.name)
    }
    var editingCustomUserAgent by rememberSaveable { mutableStateOf("") }
    var userAgentError by remember { mutableStateOf<String?>(null) }
    var stagedLocalIconFile by remember { mutableStateOf<String?>(null) }
    var iconUrlError by remember { mutableStateOf<String?>(null) }
    var isImportingLocalIcon by remember { mutableStateOf(false) }
    var actionGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val importScope = rememberCoroutineScope()
    fun discardStagedLocalIcon() {
        val group = editingUserGroup
        stagedLocalIconFile
            ?.takeIf { it != group?.localIconFile }
            ?.let { PersonalSourceIconStore.delete(context, it) }
        stagedLocalIconFile = null
    }

    fun cancelEditGroup() {
        if (isSubmitting || isImportingLocalIcon) return
        discardStagedLocalIcon()
        editingGroupId = ""
        iconUrlError = null
        editDialogVisible = false
    }

    fun saveEditedGroup() {
        val group = editingUserGroup
        val mode = PersonalSourceIconMode.fromStorage(editingIconMode)
        val userAgentMode = PersonalSourceUserAgentMode.fromStorage(editingUserAgentMode)
        val customUserAgent = editingCustomUserAgent.trim()
            .takeIf { userAgentMode == PersonalSourceUserAgentMode.CUSTOM }
        val remoteUrl = if (mode == PersonalSourceIconMode.CUSTOM_REMOTE) {
            SubscriptionFaviconLoader.customImageUrl(editingCustomIconUrl)
        } else {
            null
        }
        if (mode == PersonalSourceIconMode.CUSTOM_REMOTE && remoteUrl == null) {
            iconUrlError = "请输入有效的 HTTP 或 HTTPS 图片链接"
            return
        }
        val localFile = if (mode == PersonalSourceIconMode.LOCAL) {
            stagedLocalIconFile ?: group?.localIconFile
        } else {
            null
        }
        if (mode == PersonalSourceIconMode.LOCAL && localFile == null) return
        if (remote && userAgentMode == PersonalSourceUserAgentMode.CUSTOM && customUserAgent.isNullOrBlank()) {
            userAgentError = "固定 User-Agent 不能为空"
            return
        }

        isSubmitting = true
        val settings = GroupSettings(groupName, if (remote) SubscriptionSettings(
            subscriptionInput, userAgentMode, customUserAgent, editingAutoRefreshOnStartup, deduplicate
        ) else null)
        fun saved(result: GroupSaveResult) {
            if (result != GroupSaveResult.SAVED) {
                isSubmitting = false
                val message = when (result) {
                    GroupSaveResult.FETCH_FAILED -> "订阅下载失败或无有效节点，未保存"
                    GroupSaveResult.NOT_FOUND -> "分组已变化，请重新打开"
                    else -> "请检查组名、单个订阅地址和 UA"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } else if (creating) {
                personalGroupsExpanded = true
                searchQuery = ""
                isSubmitting = false
                editDialogVisible = false
            } else if (group != null) {
                onUpdateUserGroupIcon(
                    group.id.removePrefix("imported:"),
                    mode.name,
                    remoteUrl,
                    localFile
                ) { iconSaved ->
                    isSubmitting = false
                    if (iconSaved) {
                        if (group.localIconFile != localFile) {
                            PersonalSourceIconStore.delete(context, group.localIconFile)
                        }
                        stagedLocalIconFile
                            ?.takeIf { it != localFile }
                            ?.let { PersonalSourceIconStore.delete(context, it) }
                        stagedLocalIconFile = null
                        editingGroupId = ""
                        iconUrlError = null
                        editDialogVisible = false
                    } else {
                        Toast.makeText(
                            context,
                            "私人源已保存，但图标设置保存失败，请重试",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
        if (creating) onCreate(settings, ::saved) else onUpdate(editingGroupId, settings, ::saved)
    }

    fun editGroup(group: NodeGroupSummary) {
        discardStagedLocalIcon()
        creating = false
        remote = !group.subscriptionUrl.isNullOrBlank()
        deduplicate = group.deduplicate
        editingGroupId = group.id.removePrefix("imported:")
        groupName = group.name
        subscriptionInput = group.subscriptionUrl.orEmpty()
        editingIconMode = PersonalSourceIconMode.fromStorage(group.iconMode).name
        editingCustomIconUrl = group.customIconUrl.orEmpty()
        editingUserAgentMode = PersonalSourceUserAgentMode.fromStorage(group.userAgentMode).name
        editingCustomUserAgent = group.customUserAgent.orEmpty()
        editingAutoRefreshOnStartup = group.autoRefreshOnStartup
        userAgentError = null
        stagedLocalIconFile = null
        iconUrlError = null
        editDialogVisible = true
    }

    val localIconPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val group = editingUserGroup ?: return@rememberLauncherForActivityResult
        isImportingLocalIcon = true
        importScope.launch {
            val fileName = withContext(Dispatchers.IO) {
                PersonalSourceIconStore.importImage(
                    context.applicationContext,
                    group.id.removePrefix("imported:"),
                    uri
                )
            }
            isImportingLocalIcon = false
            if (fileName == null) {
                Toast.makeText(context, "无法读取图片，请选择有效的图片文件", Toast.LENGTH_SHORT).show()
            } else {
                stagedLocalIconFile
                    ?.takeIf { it != group.localIconFile }
                    ?.let { PersonalSourceIconStore.delete(context, it) }
                stagedLocalIconFile = fileName
                editingIconMode = PersonalSourceIconMode.LOCAL.name
                iconUrlError = null
            }
        }
    }

    fun confirmDeleteGroup(group: NodeGroupSummary) {
        editingGroupId = group.id.removePrefix("imported:")
        deletingOfficialSubscription = false
        deleteDialogVisible = true
    }

    fun confirmDeleteOfficialSubscription(group: SubscriptionGroup) {
        editingGroupId = group.sourceId
        deletingOfficialSubscription = true
        deleteDialogVisible = true
    }

    GroupListLayout(
        title = "仓库源",
        query = searchQuery,
        placeholder = "搜索仓库源名称",
        onQueryChange = { searchQuery = it },
        onBack = onBack,
        onCreateGroup = {
            creating = true
            editingGroupId = ""
            remote = false
            groupName = ""
            subscriptionInput = ""
            editingIconMode = PersonalSourceIconMode.AUTO_REMOTE.name
            editingUserAgentMode = PersonalSourceUserAgentMode.AUTO.name
            editingCustomUserAgent = ""
            editingAutoRefreshOnStartup = false
            deduplicate = true
            userAgentError = null
            editDialogVisible = true
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                visibleSubscriptionGroups.isNotEmpty() || visibleUserGroups.isNotEmpty() ->
                    LazyColumn(
                        state = groupListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = bottomContentPadding),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        if (visibleSubscriptionGroups.isNotEmpty()) {
                            item(key = "official-groups-header") {
                                GroupTypeHeader(
                                    title = "官方源",
                                    count = visibleSubscriptionGroups.size,
                                    expanded = normalizedSearchQuery.isNotEmpty() || officialGroupsExpanded,
                                    enabled = normalizedSearchQuery.isEmpty(),
                                    onToggle = {
                                        officialGroupsExpanded = !officialGroupsExpanded
                                    }
                                )
                            }
                            if (normalizedSearchQuery.isNotEmpty() || officialGroupsExpanded) {
                                itemsIndexed(
                                    items = visibleSubscriptionGroups,
                                    key = { _, group -> NodeGroupKey.Subscription(group.sourceId).value }
                                ) { index, group ->
                                    val groupId = NodeGroupKey.Subscription(group.sourceId).value
                                    val selected = selectedNodeGroupId == groupId
                                    GroupListItem(index, visibleSubscriptionGroups.size, selected) {
                                        SubscriptionGroupCard(
                                            group = group,
                                            nodeCount = nodeCounts[group.sourceId] ?: 0,
                                            isRefreshing = group.sourceId in refreshingSourceIds,
                                            selected = selected,
                                            onLongClick = { actionGroupId = groupId },
                                            onClick = { onSubscriptionSelected(group) }
                                        )
                                    }
                                }
                            }
                        }
                        if (visibleUserGroups.isNotEmpty()) {
                            item(key = "personal-groups-header") {
                                GroupTypeHeader(
                                    title = "私人源",
                                    count = visibleUserGroups.size,
                                    expanded = normalizedSearchQuery.isNotEmpty() || personalGroupsExpanded,
                                    enabled = normalizedSearchQuery.isEmpty(),
                                    onToggle = {
                                        personalGroupsExpanded = !personalGroupsExpanded
                                    }
                                )
                            }
                            if (normalizedSearchQuery.isNotEmpty() || personalGroupsExpanded) {
                                itemsIndexed(
                                    items = visibleUserGroups,
                                    key = { _, group -> group.id }
                                ) { index, group ->
                                    val selected = selectedNodeGroupId == group.id
                                    GroupListItem(index, visibleUserGroups.size, selected) {
                                        UserSubscriptionGroupCard(
                                            group = group,
                                            nodeCount = personalNodeCounts[
                                                group.id.removePrefix("imported:")
                                            ] ?: 0,
                                            isRefreshing = group.id in refreshingSourceIds,
                                            selected = selected,
                                            onLongClick = { actionGroupId = group.id },
                                            onClick = { onUserGroupSelected(group) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                isLoading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }

                else -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomContentPadding),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (normalizedSearchQuery.isNotEmpty()) {
                            "没有匹配的仓库源"
                        } else {
                            "暂无仓库源"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    when (val groupKey = NodeGroupKey.parse(actionGroupId)) {
        is NodeGroupKey.Subscription -> {
            subscriptionGroups.firstOrNull { it.sourceId == groupKey.sourceId }?.let { group ->
                SubscriptionGroupActionsDialog(
                    sourceName = group.name,
                    onDismissRequest = { actionGroupId = null },
                    onViewDetails = { onViewSubscriptionDetails(group) },
                    onRefresh = {
                        onRefreshOfficialSubscription(group.sourceId) { result ->
                            Toast.makeText(
                                context,
                                when (result) {
                                    OfficialSubscriptionRefreshResult.UPDATED -> "官方源已更新"
                                    OfficialSubscriptionRefreshResult.SECURITY_BLOCKED ->
                                        "检测到设备环境异常，官方订阅获取已被安全策略拦截。请处理异常后重试。"
                                    OfficialSubscriptionRefreshResult.BUSY -> "当前操作繁忙，请稍后重试"
                                    OfficialSubscriptionRefreshResult.FAILED -> "官方源更新失败，请检查网络后重试"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onDelete = { confirmDeleteOfficialSubscription(group) },
                    deleteLabel = "移除"
                )
            }
        }

        is NodeGroupKey.Imported -> {
            userGroups.firstOrNull { it.id == groupKey.value }?.let { group ->
                SubscriptionGroupActionsDialog(
                    sourceName = group.name,
                    onDismissRequest = { actionGroupId = null },
                    onViewDetails = { onViewUserGroupDetails(group) },
                    onImport = if (group.subscriptionUrl.isNullOrBlank()) ({ onImport(group) }) else null,
                    onMoveUp = if (group != userGroups.first()) ({ onMove(groupKey.groupId, true) }) else null,
                    onMoveDown = if (group != userGroups.last()) ({ onMove(groupKey.groupId, false) }) else null,
                    onRefresh = if (group.subscriptionUrl.isNullOrBlank()) null else ({
                        onRefreshUserGroup(groupKey.groupId) { result ->
                            val message = when (result) {
                                SubscriptionGroupRefreshResult.REFRESHED -> "私人源已更新"
                                SubscriptionGroupRefreshResult.INVALID -> "订阅内容中未找到可用节点"
                                SubscriptionGroupRefreshResult.FETCH_FAILED -> "订阅链接获取失败"
                                SubscriptionGroupRefreshResult.NOT_FOUND -> "私人源不存在"
                                SubscriptionGroupRefreshResult.BUSY -> "当前操作繁忙，请稍后重试"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }),
                    onDelete = { confirmDeleteGroup(group) },
                    onEdit = { editGroup(group) }
                )
            }
        }

        else -> Unit
    }

    if (editDialogVisible && !deleteDialogVisible) {
        val group = editingUserGroup
        val selectedMode = PersonalSourceIconMode.fromStorage(editingIconMode)
        val selectedUserAgentMode = PersonalSourceUserAgentMode.fromStorage(editingUserAgentMode)
        val selectedLocalIcon = stagedLocalIconFile ?: group?.localIconFile
        val canSaveIconSettings = when (selectedMode) {
            PersonalSourceIconMode.DEFAULT,
            PersonalSourceIconMode.AUTO_REMOTE -> true
            PersonalSourceIconMode.CUSTOM_REMOTE -> editingCustomIconUrl.isNotBlank()
            PersonalSourceIconMode.LOCAL -> selectedLocalIcon != null
        }
        val canSaveUserAgent = selectedUserAgentMode == PersonalSourceUserAgentMode.AUTO ||
            editingCustomUserAgent.isNotBlank()
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { cancelEditGroup() },
            title = { Text(if (creating) "新建分组" else if (remote) "编辑订阅分组" else "编辑普通分组") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (creating) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FilterChip(!remote, { remote = false }, { Text("普通分组") }, enabled = !isSubmitting)
                            FilterChip(remote, { remote = true }, { Text("订阅分组") }, enabled = !isSubmitting)
                        }
                    }
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("组名") },
                        enabled = !isSubmitting
                    )
                    if (remote) {
                        OutlinedTextField(
                            value = subscriptionInput,
                            onValueChange = { subscriptionInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 4,
                            label = { Text("订阅地址") },
                            placeholder = { Text("单个 HTTP 或 HTTPS 地址") },
                            enabled = !isSubmitting
                        )
                        AutoRefreshOnStartupRow(editingAutoRefreshOnStartup, !isSubmitting) {
                            editingAutoRefreshOnStartup = it
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("下载时去除重复节点", Modifier.weight(1f))
                            Switch(deduplicate, { deduplicate = it }, enabled = !isSubmitting)
                        }
                        Text(
                            text = "UA 模式",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        PersonalSourceUserAgentOption(
                            title = "自动",
                            mode = PersonalSourceUserAgentMode.AUTO,
                            selectedMode = selectedUserAgentMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = {
                                editingUserAgentMode = it.name
                                userAgentError = null
                            }
                        )
                        PersonalSourceUserAgentOption(
                            title = "自定义",
                            mode = PersonalSourceUserAgentMode.CUSTOM,
                            selectedMode = selectedUserAgentMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = {
                                editingUserAgentMode = it.name
                                userAgentError = null
                            }
                        )
                        if (selectedUserAgentMode == PersonalSourceUserAgentMode.CUSTOM) {
                            OutlinedTextField(
                                value = editingCustomUserAgent,
                                onValueChange = {
                                    editingCustomUserAgent = it
                                    userAgentError = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("固定 User-Agent") },
                                placeholder = { Text("例如：v2rayNG/2.3.7") },
                                isError = userAgentError != null,
                                supportingText = userAgentError?.let { message ->
                                    { Text(message) }
                                },
                                enabled = !isSubmitting && !isImportingLocalIcon
                            )
                        }
                    } else if (creating) {
                        Text("可先创建空分组，长按分组即可导入节点。")
                    }
                    if (!creating) {
                        Text(
                            text = "图标设置",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        PersonalIconModeOption(
                            title = "默认图标",
                            mode = PersonalSourceIconMode.DEFAULT,
                            selectedMode = selectedMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = { editingIconMode = it.name }
                        )
                        PersonalIconModeOption(
                            title = "远程自动获取（根据订阅地址）",
                            mode = PersonalSourceIconMode.AUTO_REMOTE,
                            selectedMode = selectedMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = { editingIconMode = it.name }
                        )
                        PersonalIconModeOption(
                            title = "远程指定图标链接",
                            mode = PersonalSourceIconMode.CUSTOM_REMOTE,
                            selectedMode = selectedMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = {
                                editingIconMode = it.name
                                iconUrlError = null
                            }
                        )
                        if (selectedMode == PersonalSourceIconMode.CUSTOM_REMOTE) {
                            OutlinedTextField(
                                value = editingCustomIconUrl,
                                onValueChange = {
                                    editingCustomIconUrl = it
                                    iconUrlError = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("图标图片链接") },
                                placeholder = { Text("https://example.com/icon.png") },
                                isError = iconUrlError != null,
                                supportingText = iconUrlError?.let { message ->
                                    { Text(message) }
                                },
                                enabled = !isSubmitting && !isImportingLocalIcon
                            )
                        }
                        PersonalIconModeOption(
                            title = "本地选择图标",
                            mode = PersonalSourceIconMode.LOCAL,
                            selectedMode = selectedMode,
                            enabled = !isSubmitting && !isImportingLocalIcon,
                            onSelect = { editingIconMode = it.name }
                        )
                        if (selectedMode == PersonalSourceIconMode.LOCAL) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (selectedLocalIcon == null) {
                                        "尚未选择图片"
                                    } else {
                                        "已选择本地图片"
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(
                                    onClick = { localIconPicker.launch(arrayOf("image/*")) },
                                    enabled = !isSubmitting && !isImportingLocalIcon
                                ) {
                                    if (isImportingLocalIcon) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                    } else {
                                        Text(if (selectedLocalIcon == null) "选择图片" else "更换图片")
                                    }
                                }
                            }
                        }
                        Text(
                            text = "远程图标不可用时会继续显示默认图标。",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            dismissButton = {
                DialogAction(
                    onClick = { cancelEditGroup() },
                    enabled = !isSubmitting && !isImportingLocalIcon
                ) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    onClick = { saveEditedGroup() },
                    enabled = (creating || group != null) && groupName.isNotBlank() &&
                        canSaveIconSettings && (!remote || (canSaveUserAgent && subscriptionInput.isNotBlank())) &&
                        !isSubmitting && !isImportingLocalIcon
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Text(if (creating) "创建" else "保存")
                    }
                }
            }
        )
    }

    if (deleteDialogVisible) {
        AppAlertDialog(
            onDismissRequest = { if (!isSubmitting) deleteDialogVisible = false },
            title = { Text(if (deletingOfficialSubscription) "移除官方源？" else "删除私人源？") },
            text = {
                Text(
                    if (deletingOfficialSubscription) {
                        "将从本机移除此官方订阅的节点；下次刷新后订阅可能重新出现。"
                    } else {
                        "删除后，该组及其中的节点都会被移除，且无法恢复。"
                    }
                )
            },
            dismissButton = {
                DialogAction(
                    onClick = { deleteDialogVisible = false },
                    enabled = !isSubmitting
                ) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    onClick = {
                        isSubmitting = true
                        val onComplete: (Boolean) -> Unit = { success ->
                            isSubmitting = false
                            if (success) {
                                deleteDialogVisible = false
                                editDialogVisible = false
                                deletingOfficialSubscription = false
                            }
                        }
                        if (deletingOfficialSubscription) {
                            onDeleteOfficialSubscription(editingGroupId, onComplete)
                        } else {
                            onDeleteSubscriptionGroup(editingGroupId, onComplete)
                        }
                    },
                    enabled = !isSubmitting
                ) {
                    Text("删除")
                }
            }
        )
    }

}
