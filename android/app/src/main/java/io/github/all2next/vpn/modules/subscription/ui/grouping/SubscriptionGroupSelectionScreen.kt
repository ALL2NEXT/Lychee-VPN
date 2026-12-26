package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupRefreshResult
import io.github.all2next.vpn.modules.subscription.api.GroupSettings
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSettings
import io.github.all2next.vpn.modules.subscription.api.GroupSaveResult
import android.content.ClipboardManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TextButton
import io.github.all2next.vpn.modules.subscription.api.OfficialSubscriptionRefreshResult
import android.widget.Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import kotlinx.coroutines.flow.Flow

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
    val selectedNodeGroupId by screenState.selectedNodeGroupId.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val refreshingSourceIds by screenState.refreshingWarehouseGroupIds
        .collectAsStateWithLifecycle()
    SubscriptionGroupSelectionScreen(
        subscriptionGroups = subscriptionGroups,
        refreshingSourceIds = refreshingSourceIds,
        userGroups = userGroups,
        selectedNodeGroupId = selectedNodeGroupId,
        isLoading = isLoading,
        onSubscriptionSelected = onSubscriptionSelected,
        onViewSubscriptionDetails = onViewSubscriptionDetails,
        onUserGroupSelected = onUserGroupSelected,
        onViewUserGroupDetails = onViewUserGroupDetails,
        onImport = onImport,
        onCreate = screenState::createGroup,
        onUpdate = screenState::updateGroup,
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
    isLoading: Boolean,
    reselectEvents: Flow<Unit>,
    onSubscriptionSelected: (SubscriptionGroup) -> Unit,
    onViewSubscriptionDetails: (SubscriptionGroup) -> Unit,
    onUserGroupSelected: (NodeGroupSummary) -> Unit,
    onViewUserGroupDetails: (NodeGroupSummary) -> Unit,
    onImport: (NodeGroupSummary) -> Unit,
    onCreate: (GroupSettings, (GroupSaveResult) -> Unit) -> Unit,
    onUpdate: (String, GroupSettings, (GroupSaveResult) -> Unit) -> Unit,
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
    val editingUserGroup = userGroups.firstOrNull { it.id == NodeGroupKey.Imported(editingGroupId).value }
    var editingUserAgentMode by rememberSaveable {
        mutableStateOf(PersonalSourceUserAgentMode.AUTO.name)
    }
    var editingCustomUserAgent by rememberSaveable { mutableStateOf("") }
    var userAgentError by remember { mutableStateOf<String?>(null) }
    var actionGroupId by rememberSaveable { mutableStateOf<String?>(null) }

    fun cancelEditGroup() {
        if (isSubmitting) return
        editingGroupId = ""
        editDialogVisible = false
    }

    fun saveEditedGroup() {
        val userAgentMode = PersonalSourceUserAgentMode.fromStorage(editingUserAgentMode)
        val customUserAgent = editingCustomUserAgent.trim()
            .takeIf { userAgentMode == PersonalSourceUserAgentMode.CUSTOM }
        if (remote && userAgentMode == PersonalSourceUserAgentMode.CUSTOM && customUserAgent.isNullOrBlank()) {
            userAgentError = "固定 User-Agent 不能为空"
            return
        }

        isSubmitting = true
        val settings = GroupSettings(groupName, if (remote) SubscriptionSettings(
            subscriptionInput, userAgentMode, customUserAgent
        ) else null)
        fun saved(result: GroupSaveResult) {
            if (result != GroupSaveResult.SAVED) {
                isSubmitting = false
                val message = when (result) {
                    GroupSaveResult.FETCH_FAILED -> "订阅下载失败或无有效节点，未保存"
                    GroupSaveResult.NOT_FOUND -> "分组已变化，请重新打开"
                    else -> if (creating) "请检查订阅地址和 UA" else "请检查组名、单个订阅地址和 UA"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } else {
                if (creating) {
                    personalGroupsExpanded = true
                    searchQuery = ""
                }
                isSubmitting = false
                editingGroupId = ""
                userAgentError = null
                editDialogVisible = false
            }
        }
        if (creating) onCreate(settings, ::saved) else onUpdate(editingGroupId, settings, ::saved)
    }

    fun editGroup(group: NodeGroupSummary) {
        creating = false
        remote = !group.subscriptionUrl.isNullOrBlank()
        editingGroupId = group.id.removePrefix("imported:")
        groupName = group.name
        subscriptionInput = group.subscriptionUrl.orEmpty()
        editingUserAgentMode = PersonalSourceUserAgentMode.fromStorage(group.userAgentMode).name
        editingCustomUserAgent = group.customUserAgent.orEmpty()
        userAgentError = null
        editDialogVisible = true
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
            editingUserAgentMode = PersonalSourceUserAgentMode.AUTO.name
            editingCustomUserAgent = ""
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
                                items(
                                    items = visibleSubscriptionGroups,
                                    key = { group -> NodeGroupKey.Subscription(group.sourceId).value }
                                ) { group ->
                                    val groupId = NodeGroupKey.Subscription(group.sourceId).value
                                    val selected = selectedNodeGroupId == groupId
                                    SubscriptionGroupCard(
                                        group = group,
                                        isRefreshing = group.sourceId in refreshingSourceIds,
                                        selected = selected,
                                        onLongClick = { actionGroupId = groupId },
                                        onClick = { onSubscriptionSelected(group) }
                                    )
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
                                items(
                                    items = visibleUserGroups,
                                    key = { group -> group.id }
                                ) { group ->
                                    val selected = selectedNodeGroupId == group.id
                                    UserSubscriptionGroupCard(
                                        group = group,
                                        isRefreshing = group.id in refreshingSourceIds,
                                        selected = selected,
                                        onLongClick = { actionGroupId = group.id },
                                        onClick = { onUserGroupSelected(group) }
                                    )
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
        val selectedUserAgentMode = PersonalSourceUserAgentMode.fromStorage(editingUserAgentMode)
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
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf("普通分组", "订阅分组").forEachIndexed { index, title ->
                                SegmentedButton(
                                    selected = remote == (index == 1),
                                    onClick = { remote = index == 1 },
                                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                                    enabled = !isSubmitting
                                ) { Text(title) }
                            }
                        }
                    }
                    @Composable
                    fun NameField() {
                        OutlinedTextField(
                            value = groupName,
                            onValueChange = { groupName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(if (creating) "组名（选填）" else "组名") },
                            enabled = !isSubmitting
                        )
                    }
                    if (!creating) NameField()
                    if (remote) {
                        OutlinedTextField(
                            value = subscriptionInput,
                            onValueChange = { subscriptionInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 4,
                            label = { Text("订阅地址") },
                            placeholder = if (creating) null else { { Text("单个 HTTP 或 HTTPS 地址") } },
                            trailingIcon = if (creating) {
                                {
                                    IconButton(enabled = !isSubmitting, onClick = {
                                        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                                        if (clip != null && clip.itemCount > 0) {
                                            clip.getItemAt(0).text?.let { subscriptionInput = it.toString().trim() }
                                        }
                                    }) { Icon(Icons.Default.ContentPaste, "粘贴订阅地址") }
                                }
                            } else null,
                            enabled = !isSubmitting
                        )
                    }
                    if (creating) NameField()
                    var advanced by rememberSaveable { mutableStateOf(false) }
                    if (creating && remote) {
                        TextButton(onClick = { advanced = !advanced }, enabled = !isSubmitting) {
                            Text("高级设置")
                            Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                        }
                    }
                    if (remote && (!creating || advanced)) {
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
                            enabled = !isSubmitting,
                            onSelect = {
                                editingUserAgentMode = it.name
                                userAgentError = null
                            }
                        )
                        PersonalSourceUserAgentOption(
                            title = "自定义",
                            mode = PersonalSourceUserAgentMode.CUSTOM,
                            selectedMode = selectedUserAgentMode,
                            enabled = !isSubmitting,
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
                                enabled = !isSubmitting
                            )
                        }
                    }
                }
            },
            dismissButton = {
                DialogAction(
                    onClick = { cancelEditGroup() },
                    enabled = !isSubmitting
                ) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    onClick = { saveEditedGroup() },
                    enabled = (creating || (group != null && groupName.isNotBlank())) &&
                        (!remote || (canSaveUserAgent && subscriptionInput.isNotBlank())) &&
                        !isSubmitting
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
