package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.modules.subscription.api.NodeGroupingDetailRequest
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import kotlinx.coroutines.flow.Flow

@Composable
internal fun ConnectionGroupingDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onNodeSelected: (Node, NodeGroupKey) -> Unit,
    onUrlTestSelected: (NodeGroupKey) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    detailRequest: NodeGroupingDetailRequest? = null,
    onDetailRequestConsumed: (NodeGroupingDetailRequest) -> Unit = {}
) {
    val available by screenState.connectionGroups.collectAsStateWithLifecycle()
    val runtime by screenState.runtime.collectAsStateWithLifecycle()
    val settings by screenState.connectionSettings.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val subscriptionGroups by screenState.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    val allSubscriptionNodes by screenState.allSubscriptionNodes.collectAsStateWithLifecycle()
    val selectedSourceIds by screenState.regionGroupingSourceIds.collectAsStateWithLifecycle()
    val testing by screenState.isTesting.collectAsStateWithLifecycle()
    val subscriptionNodeCounts = remember(allSubscriptionNodes) {
        allSubscriptionNodes
            .asSequence()
            .filter { it.source == NodeSource.SUBSCRIPTION }
            .mapNotNull { it.subscriptionSourceId }
            .groupingBy { it }
            .eachCount()
    }
    val sourceOptions = buildList {
        subscriptionGroups.forEach { group ->
            add(
                CountryGroupingSourceOption(
                    id = NodeGroupKey.Subscription(group.sourceId).value,
                    name = group.name,
                    kind = "官方源",
                    nodeCount = subscriptionNodeCounts[group.sourceId] ?: 0
                )
            )
        }
        personalGroups.forEach { group ->
            add(
                CountryGroupingSourceOption(
                    id = group.id,
                    name = group.name,
                    kind = "私人源",
                    nodeCount = group.nodeCount
                )
            )
        }
    }

    var sourceDialogVisible by rememberSaveable { mutableStateOf(false) }
    var draftSourceIds by remember { mutableStateOf(emptySet<String>()) }
    var detailRegionCode by rememberSaveable { mutableStateOf<String?>(null) }
    var detailGroupName by rememberSaveable { mutableStateOf("") }
    var pendingNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    val availableSourceIds = sourceOptions.mapTo(mutableSetOf()) { it.id }

    LaunchedEffect(detailRequest) {
        val request = detailRequest ?: return@LaunchedEffect
        val key = request.groupKey as? NodeGroupKey.Region
        if (key != null) {
            detailRegionCode = key.regionCode
            detailGroupName = request.groupName
            pendingNodeId = request.nodeId
        }
        onDetailRequestConsumed(request)
    }

    val activeRegionCode = detailRegionCode
    if (activeRegionCode != null) {
        val key = NodeGroupKey.Region(activeRegionCode)
        val detailGroup = available.firstOrNull { it.key == key }
        val title = detailGroup?.name ?: detailGroupName.ifBlank { "地区" }
        SubscriptionGroupingDestination(
            screenState = screenState,
            nodesOverride = detailGroup?.nodes.orEmpty(),
            groupKey = key,
            groupName = title,
            targetNodeId = pendingNodeId,
            onTargetHandled = { pendingNodeId = null },
            screenTitle = title,
            onNodeSelected = { node -> onNodeSelected(node, key) },
            onUrlTestSelected = { onUrlTestSelected(key) },
            onBack = {
                detailRegionCode = null
                detailGroupName = ""
                pendingNodeId = null
            },
            showBackNavigation = true,
            bottomContentPadding = bottomContentPadding,
            reselectEvents = reselectEvents
        )
    } else {
        ConnectionGroupList(
            groups = available,
            runtime = runtime,
            settings = settings,
            isLoading = isLoading,
            noSources = selectedSourceIds?.isEmpty() == true,
            filtered = selectedSourceIds != null,
            testing = testing,
            reselectEvents = reselectEvents,
            bottomContentPadding = bottomContentPadding,
            onBack = onBack,
            onFilter = {
                draftSourceIds = selectedSourceIds?.intersect(availableSourceIds) ?: availableSourceIds
                sourceDialogVisible = true
            },
            onSelectGroup = { group ->
                screenState.onConnectionSelected(ConnectionTarget(group = group.key))
            },
            onOpenGroup = { group, nodeId ->
                detailRegionCode = (group.key as NodeGroupKey.Region).regionCode
                detailGroupName = group.name
                pendingNodeId = nodeId
            },
            onApply = screenState.applyChanges,
            onTest = { nodes ->
                screenState.runManualGroupTest(nodes, ManualGroupTestStage.URL_TEST)
            }
        )
    }

    if (sourceDialogVisible) {
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { sourceDialogVisible = false },
            title = { Text("来源") },
            text = {
                val selectedCount = draftSourceIds.count { it in availableSourceIds }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "选择参与地区分组的原始分组。未选择的来源不会进入全球及地区分组。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "已选择 $selectedCount / ${sourceOptions.size}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { draftSourceIds = availableSourceIds },
                            enabled = selectedCount < sourceOptions.size
                        ) { Text("全选") }
                        TextButton(
                            onClick = { draftSourceIds = emptySet() },
                            enabled = selectedCount > 0
                        ) { Text("清空") }
                    }
                    if (sourceOptions.isEmpty()) {
                        Text(
                            "暂无可选来源，请先在“节点源”中添加订阅。",
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(sourceOptions, key = CountryGroupingSourceOption::id) { option ->
                                val checked = option.id in draftSourceIds
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .toggleable(value = checked, role = Role.Checkbox) {
                                            draftSourceIds = if (checked) draftSourceIds - option.id
                                            else draftSourceIds + option.id
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            option.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "${option.kind} · ${option.nodeCount} 个节点",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Checkbox(checked = checked, onCheckedChange = null)
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                DialogAction(onClick = { sourceDialogVisible = false }) { Text("取消") }
            },
            confirmButton = {
                DialogAction(
                    onClick = {
                        screenState.setRegionGroupingSourceIds(draftSourceIds)
                        sourceDialogVisible = false
                    }
                ) { Text("应用") }
            }
        )
    }
}

@Composable
internal fun ConnectionGroupList(
    groups: List<ConnectionGroup>,
    runtime: ConnectionRuntime?,
    settings: ConnectionSettings,
    isLoading: Boolean,
    noSources: Boolean,
    filtered: Boolean,
    testing: Boolean,
    reselectEvents: Flow<Unit>,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onFilter: () -> Unit,
    onSelectGroup: (ConnectionGroup) -> Unit,
    onOpenGroup: (ConnectionGroup, String?) -> Unit,
    onApply: () -> Unit,
    onTest: (List<Node>) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var actionGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    var testingGroup by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(testing) { if (!testing) testingGroup = null }
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { listState.animateScrollToItem(0) }
    }
    val visibleGroups = remember(groups, query) { groups.filterFor(query) }
    val activeKey = runtime?.pool?.takeIf { it.nodes.isNotEmpty() }?.group
        ?: settings.selectedGroup

    fun liveRuntimeFor(group: ConnectionGroup): ConnectionRuntime? =
        runtime?.takeIf { it.pool.group == group.key && it.pool.nodes.isNotEmpty() }

    fun automaticFor(group: ConnectionGroup): Boolean =
        liveRuntimeFor(group)?.automatic ?: settings.isAutomatic(group.key)

    fun actualExitNodeFor(group: ConnectionGroup): Node? {
        val liveRuntime = liveRuntimeFor(group)
        return liveRuntime?.exit() ?: if (!automaticFor(group)) {
            group.nodeById(settings.manualNodeId(group.key))
        } else {
            null
        }
    }

    fun startGroupTest(group: ConnectionGroup) {
        if (testing || group.nodes.isEmpty() || runtime?.reachable == false) return
        testingGroup = group.key.value
        onTest(group.nodes)
    }

    GroupListLayout(
        title = "地区",
        query = query,
        placeholder = "搜索地区、节点或来源",
        onQueryChange = {
            query = it
            listState.requestScrollToItem(0)
        },
        onBack = onBack,
        filterLabel = "来源",
        filtered = filtered,
        onFilter = onFilter
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding + 8.dp)
        ) {
            if (runtime != null) item(key = "runtime-status") {
                ConnectionRuntimeStatus(runtime, onApply)
            }
            if (visibleGroups.isEmpty()) item {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isLoading) CircularProgressIndicator() else Text(
                        when {
                            query.isNotBlank() -> "没有匹配的地区或节点"
                            noSources -> "请点击右上角“来源”选择原始分组"
                            else -> "暂无可用节点"
                        }
                    )
                }
            }
            for (group in visibleGroups) {
                val key = group.key.value
                val fullGroup = groups.firstOrNull { it.key == group.key } ?: group
                val liveRuntime = liveRuntimeFor(fullGroup)
                val automatic = automaticFor(fullGroup)
                val actualExitNode = actualExitNodeFor(fullGroup)
                val subtitle = when {
                    liveRuntime != null -> actualExitNode?.getDisplayName() ?: "等待内核状态"
                    automatic -> "自动选择"
                    else -> actualExitNode?.getDisplayName()
                        ?: fullGroup.nodes.firstOrNull()?.getDisplayName()
                        ?: "未选择节点"
                }
                item(key = key, contentType = "region-card") {
                    GroupCard(
                        modifier = Modifier,
                        name = fullGroup.name,
                        subtitle = subtitle,
                        isRefreshing = testing && testingGroup == key,
                        updatedAt = null,
                        statusText = "${fullGroup.nodes.size} 个节点",
                        selected = activeKey == fullGroup.key,
                        onLongClickLabel = "打开地区操作菜单",
                        onLongClick = { actionGroupKey = key },
                        onClick = { onSelectGroup(fullGroup) }
                    )
                }
            }
        }
    }

    groups.firstOrNull { it.key.value == actionGroupKey }?.let { group ->
        val exitNode = actualExitNodeFor(group)
        val canTest = !testing && runtime?.reachable != false && group.nodes.isNotEmpty()
        GroupActionsDialog(
            title = group.name,
            actions = listOf(
                GroupDialogAction(
                    label = "详情",
                    icon = Icons.Rounded.ChevronRight,
                    onClick = { onOpenGroup(group, null) }
                ),
                GroupDialogAction(
                    label = "定位当前节点",
                    icon = Icons.Rounded.MyLocation,
                    enabled = exitNode != null,
                    onClick = { onOpenGroup(group, exitNode?.id) }
                ),
                GroupDialogAction(
                    label = "测速",
                    icon = Icons.Rounded.Bolt,
                    enabled = canTest,
                    onClick = { startGroupTest(group) }
                )
            ),
            onDismissRequest = { actionGroupKey = null }
        )
    }
}

@Composable
private fun ConnectionRuntimeStatus(runtime: ConnectionRuntime, onApply: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(
            if (!runtime.reachable) "暂时无法读取内核状态"
            else "当前出口  ${runtime.exit()?.getDisplayName() ?: "等待内核选择"}",
            style = MaterialTheme.typography.titleSmall
        )
        if (runtime.activeExits.isNotEmpty()) {
            val names = runtime.activeExits.mapNotNull {
                runtime.pool.nodes[it]?.getDisplayName()
            }
            Text(
                "活跃出口  ${names.joinToString("、")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (runtime.pending) {
            Text(
                "当前分组候选节点或测试参数已变化，需要重新加载内核配置。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = onApply,
                enabled = runtime.pool.nodes.isNotEmpty()
            ) { Text("应用新配置") }
        }
    }
}

internal fun List<ConnectionGroup>.filterFor(query: String): List<ConnectionGroup> {
    val filter = query.trim()
    if (filter.isEmpty()) return this
    return mapNotNull { group ->
        val code = (group.key as? NodeGroupKey.Region)?.regionCode
        when {
            group.name.contains(filter, true) || code?.contains(filter, true) == true -> group
            else -> group.nodes.filter { node ->
                node.name.contains(filter, true) ||
                    node.getDisplayName().contains(filter, true) ||
                    node.getConnectionGroupName().contains(filter, true) ||
                    node.subscriptionSourceName.orEmpty().contains(filter, true)
            }.takeIf(List<Node>::isNotEmpty)?.let { group.copy(nodes = it) }
        }
    }
}
