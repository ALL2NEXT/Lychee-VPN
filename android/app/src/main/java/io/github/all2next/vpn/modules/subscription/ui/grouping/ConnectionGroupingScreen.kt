package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.modules.node.api.NodeTestResult
import io.github.all2next.vpn.modules.node.api.ui.nodeListProtocolLabel
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.outboundTag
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
    requestedCountry: String?
) {
    val available by screenState.connectionGroups.collectAsStateWithLifecycle()
    val runtime by screenState.runtime.collectAsStateWithLifecycle()
    val settings by screenState.connectionSettings.collectAsStateWithLifecycle()
    val selectedGroupId by screenState.selectedNodeGroupId.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val subscriptionGroups by screenState.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    val allSubscriptionNodes by screenState.allSubscriptionNodes.collectAsStateWithLifecycle()
    val selectedSourceIds by screenState.regionGroupingSourceIds.collectAsStateWithLifecycle()
    val testing by screenState.isTesting.collectAsStateWithLifecycle()
    val testingNodes by screenState.testingNodeIds.collectAsStateWithLifecycle()
    val results by screenState.allNodeTestResults.collectAsStateWithLifecycle()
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
    val availableSourceIds = sourceOptions.mapTo(mutableSetOf()) { it.id }
    ConnectionGroupList(
        groups = available,
        runtime = runtime,
        settings = settings,
        selectedGroupId = selectedGroupId,
        isLoading = isLoading,
        noSources = selectedSourceIds?.isEmpty() == true,
        filtered = selectedSourceIds != null,
        testing = testing,
        testingNodes = testingNodes,
        results = results,
        requestedCountry = requestedCountry,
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
        onUrlTestSelected = { group -> onUrlTestSelected(group.key) },
        onNodeSelected = { group, node ->
            onNodeSelected(node, group.key)
        },
        onApply = screenState.applyChanges,
        onTest = { nodes ->
            screenState.runManualGroupTest(nodes, ManualGroupTestStage.URL_TEST)
        }
    )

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConnectionGroupList(
    groups: List<ConnectionGroup>,
    runtime: ConnectionRuntime?,
    settings: ConnectionSettings,
    selectedGroupId: String?,
    isLoading: Boolean,
    noSources: Boolean,
    filtered: Boolean,
    testing: Boolean,
    testingNodes: Set<String>,
    results: Map<String, NodeTestResult>,
    requestedCountry: String?,
    reselectEvents: Flow<Unit>,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onFilter: () -> Unit,
    onSelectGroup: (ConnectionGroup) -> Unit,
    onUrlTestSelected: (ConnectionGroup) -> Unit,
    onNodeSelected: (ConnectionGroup, Node) -> Unit,
    onApply: () -> Unit,
    onTest: (List<Node>) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val listState = rememberLazyListState()
    var locate by remember { mutableStateOf<GroupLocation?>(null) }
    var testingGroup by rememberSaveable { mutableStateOf<String?>(null) }
    val samples = remember(runtime?.pool) { mutableStateMapOf<String, Long>() }
    LaunchedEffect(testing) { if (!testing) testingGroup = null }
    LaunchedEffect(requestedCountry) {
        val key = requestedCountry?.let { NodeGroupKey.Region(it) } ?: return@LaunchedEffect
        query = ""
        expanded = expanded + key.value
        locate = GroupLocation(key.value)
    }
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { listState.animateScrollToItem(0) }
    }
    val visibleGroups = remember(groups, query) { groups.filterFor(query) }
    val activeKey = runtime?.pool?.takeIf { it.nodes.isNotEmpty() }?.group
        ?: settings.selectedGroup
    fun startGroupTest(group: ConnectionGroup) {
        if (testing || group.nodes.isEmpty()) return
        val key = group.key.value
        testingGroup = key
        val now = System.currentTimeMillis()
        if (runtime != null) group.nodes.forEach { samples[it.id] = now }
        onTest(group.nodes)
    }

    GroupListLayout(
        title = "地区",
        query = query,
        placeholder = "搜索地区、节点或来源",
        onQueryChange = {
            query = it
            locate = null
            listState.requestScrollToItem(0)
        },
        onBack = onBack,
        filterLabel = "来源",
        filtered = filtered,
        onFilter = onFilter
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = connectionColumns(maxWidth.value - 20f, LocalDensity.current.fontScale)
            val statusCount = if (runtime == null) 0 else 1
            LaunchedEffect(locate, visibleGroups, columns, expanded, statusCount) {
                val target = locate ?: return@LaunchedEffect
                val index = visibleGroups.itemIndex(
                    target.header, target.nodeName, expanded, columns
                ) ?: return@LaunchedEffect
                listState.animateScrollToItem(index + statusCount, -target.inset)
                locate = null
            }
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
                    val open = key in expanded
                    val liveRuntime = runtime?.takeIf {
                        it.pool.group == group.key && it.pool.nodes.isNotEmpty()
                    }
                    val live = liveRuntime != null
                    val automatic = liveRuntime?.automatic ?: settings.isAutomatic(group.key)
                    val automaticExitTag = liveRuntime?.automaticExit
                    val automaticExitNode = if (liveRuntime != null) {
                        automaticExitTag?.let(liveRuntime.pool.nodes::get)
                    } else {
                        null
                    }
                    val manualExitNode = when {
                        liveRuntime != null && !automatic -> liveRuntime.exit()
                        !live && !automatic -> group.nodeById(settings.manualNodeId(group.key))
                        else -> null
                    }
                    val currentExitNode = liveRuntime?.exit() ?: manualExitNode
                    val selectedName = when {
                        live -> currentExitNode?.getDisplayName() ?: "等待内核状态"
                        automatic -> null
                        else -> manualExitNode?.getDisplayName()
                            ?: group.nodes.firstOrNull()?.getDisplayName()
                    }
                    val canTest = !testing && runtime?.reachable != false
                    val urlTestState = UrlTestCardState(
                        selected = automatic,
                        actualNodeName = when {
                            live && automaticExitNode != null ->
                                "自动 · ${automaticExitNode.getDisplayName()}"
                            live -> "等待内核选择"
                            else -> "自动选择"
                        },
                        delay = if (liveRuntime != null) {
                            liveRuntime.delayForNodeTag(automaticExitTag)
                        } else {
                            null
                        },
                        templateNode = automaticExitNode ?: manualExitNode ?: group.nodes.firstOrNull()
                    )
                    stickyHeader(key = key, contentType = "group-header") { index ->
                        val pinned by remember(index, listState.firstVisibleItemIndex) {
                            androidx.compose.runtime.derivedStateOf {
                                listState.firstVisibleItemIndex > index
                            }
                        }
                        ConnectionGroupHeader(
                            group = group,
                            selectedName = selectedName,
                            expanded = open,
                            collapsible = true,
                            pinned = pinned,
                            testing = testing && testingGroup == key,
                            canTest = canTest,
                            active = activeKey == group.key,
                            onSelectGroup = { onSelectGroup(group) },
                            onToggle = {
                                if (pinned) listState.requestScrollToItem(index)
                                expanded = if (open) expanded - key else expanded + key
                            },
                            onLocate = {
                                if (currentExitNode != null &&
                                    group.nodes.none { it.id == currentExitNode.id }
                                ) {
                                    query = ""
                                }
                                val height = listState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == key }?.size
                                locate = GroupLocation(key, currentExitNode?.id, height ?: 0)
                            },
                            onTest = { startGroupTest(group) }
                        )
                    }
                    if (!open) continue
                    val rows = group.rowCount(columns)
                    items(rows, key = { "$key/$it" }, contentType = { "group-row" }) { row ->
                        val last = row == rows - 1
                        Row(
                            Modifier.fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(0.dp, 0.dp, if (last) 24.dp else 0.dp, if (last) 24.dp else 0.dp)
                                )
                                .padding(
                                    start = 10.dp,
                                    end = 10.dp,
                                    bottom = if (last) 10.dp else 8.dp
                                ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            repeat(columns) { column ->
                                val cardIndex = row * columns + column
                                if (cardIndex > group.nodes.size) {
                                    Spacer(Modifier.weight(1f))
                                    return@repeat
                                }
                                if (cardIndex == 0) {
                                    ConnectionNodeCard(
                                        modifier = Modifier.weight(1f),
                                        name = "URLTest",
                                        type = urlTestState.actualNodeName
                                            ?: "自动选择",
                                        isSelected = urlTestState.selected,
                                        delay = urlTestState.delay,
                                        testing = testing && testingGroup == key,
                                        canTest = canTest,
                                        onSelect = { onUrlTestSelected(group) },
                                        onTest = { startGroupTest(group) }
                                    )
                                    return@repeat
                                }
                                val node = group.nodes[cardIndex - 1]
                                val result = results[node.id]
                                val delay = if (liveRuntime == null) {
                                    (result?.urlTestLatency ?: node.urlTestLatency)
                                        .takeUnless { it == -1 }
                                } else {
                                    when {
                                        !liveRuntime.reachable -> null
                                        result != null &&
                                            result.lastTestStage == ManualGroupTestStage.URL_TEST.name &&
                                            result.updatedAt >= (samples[node.id] ?: Long.MAX_VALUE) ->
                                            result.urlTestLatency
                                        node.outboundTag in liveRuntime.unavailable -> -2
                                        else -> liveRuntime.delays[node.outboundTag]
                                    }
                                }
                                ConnectionNodeCard(
                                    modifier = Modifier.weight(1f),
                                    name = node.getDisplayName(),
                                    type = node.nodeListProtocolLabel(),
                                    isSelected = !automatic && manualExitNode?.id == node.id,
                                    delay = delay,
                                    testing = node.id in testingNodes,
                                    canTest = canTest,
                                    onSelect = { onNodeSelected(group, node) },
                                    onTest = {
                                        testingGroup = null
                                        onTest(listOf(node))
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class GroupLocation(
    val header: String,
    val nodeName: String? = null,
    val inset: Int = 0
)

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

internal fun connectionColumns(width: Float, fontScale: Float): Int {
    val usable = width / fontScale.coerceAtLeast(1f)
    return if (usable < 248f) 1 else kotlin.math.ceil(usable / 250f).toInt().coerceAtLeast(2)
}

internal fun ConnectionGroup.rowCount(columns: Int): Int =
    (nodes.size + 1 + columns - 1) / columns

internal fun List<ConnectionGroup>.itemIndex(
    header: String,
    member: String?,
    expanded: Collection<String>,
    columns: Int
): Int? {
    var index = 0
    for (group in this) {
        if (group.key.value == header) {
            val position = group.nodes.indexOfFirst { it.id == member }
            return if (position < 0 || header !in expanded) index
            else index + 1 + (position + 1) / columns
        }
        index++
        if (group.key.value in expanded) index += group.rowCount(columns)
    }
    return null
}
