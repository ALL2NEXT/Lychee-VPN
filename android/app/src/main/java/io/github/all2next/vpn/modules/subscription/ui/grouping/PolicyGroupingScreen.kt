package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.all2next.vpn.shared.model.*
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import kotlinx.coroutines.flow.Flow

@Composable
internal fun PolicyGroupingDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    requestedCountry: String?
) {
    val available by screenState.policyPool.collectAsStateWithLifecycle()
    val runtime by screenState.runtime.collectAsStateWithLifecycle()
    val prefs by screenState.policySettings.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val subscriptionGroups by screenState.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    val allSubscriptionNodes by screenState.allSubscriptionNodes.collectAsStateWithLifecycle()
    val selectedSourceIds by screenState.countryGroupingSourceIds.collectAsStateWithLifecycle()
    val subscriptionNodeCounts = remember(allSubscriptionNodes) {
        allSubscriptionNodes
            .asSequence()
            .filter { it.source == NodeSource.SUBSCRIPTION }
            .mapNotNull { node -> node.subscriptionSourceId }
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
    val testing by screenState.isTesting.collectAsStateWithLifecycle()
    val testingNodes by screenState.testingNodeIds.collectAsStateWithLifecycle()
    val results by screenState.allNodeTestResults.collectAsStateWithLifecycle()
    PolicyGroupList(
        available = available, runtime = runtime, settings = prefs, isLoading = isLoading,
        noSources = selectedSourceIds?.isEmpty() == true, filtered = selectedSourceIds != null,
        testing = testing, testingNodes = testingNodes, results = results,
        requestedCountry = requestedCountry, reselectEvents = reselectEvents, bottomContentPadding = bottomContentPadding,
        onBack = onBack,
        onFilter = {
            draftSourceIds = selectedSourceIds?.intersect(availableSourceIds) ?: availableSourceIds
            sourceDialogVisible = true
        },
        onUnfoldedChange = screenState::setPolicyUnfolded,
        onSelect = screenState.selectPolicy,
        onApply = screenState.applyChanges,
        onTest = { screenState.runManualGroupTest(it, ManualGroupTestStage.URL_TEST) }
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
                        text = "勾选参与策略组的来源。未勾选的来源不会纳入策略组；修改后列表会立即刷新，已连接时需要重建连接才能应用新配置。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (sourceOptions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "已选择 $selectedCount / ${sourceOptions.size}",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { draftSourceIds = availableSourceIds },
                            enabled = selectedCount < sourceOptions.size
                        ) {
                            Text("全选")
                        }
                        TextButton(
                            onClick = { draftSourceIds = emptySet() },
                            enabled = selectedCount > 0
                        ) {
                            Text("清空")
                        }
                    }
                    if (sourceOptions.isEmpty()) {
                        Text(
                            text = "暂无可用来源，请先在仓库源中添加官方或私人订阅。",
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .toggleable(value = checked, role = Role.Checkbox) {
                                            draftSourceIds = if (checked) {
                                                draftSourceIds - option.id
                                            } else {
                                                draftSourceIds + option.id
                                            }
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = option.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${option.kind} · ${option.nodeCount} 个节点",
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
                DialogAction(onClick = { sourceDialogVisible = false }) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    onClick = {
                        screenState.setCountryGroupingSourceIds(draftSourceIds)
                        sourceDialogVisible = false
                    }
                ) {
                    Text("应用")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PolicyGroupList(
    available: PolicyPool,
    runtime: PolicyRuntime?,
    settings: PolicySettings,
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
    onUnfoldedChange: (Set<String>) -> Unit,
    onSelect: (Map<String, String>) -> Unit,
    onApply: () -> Unit,
    onTest: (List<Node>) -> Unit
) {
    // 来源筛选变化后立即展示新配置池；旧内核池仅在配置一致时继续作为交互状态来源。
    val runtimePool = runtime?.takeIf { current ->
        !current.pending &&
            (available.nodes.isEmpty() || current.pool.sameConfiguration(available))
    }?.pool
    val pool = runtimePool ?: available
    val liveRuntime = runtime?.takeIf { runtimePool != null }
    var query by rememberSaveable { mutableStateOf("") }
    var expandedOverride by remember { mutableStateOf<Set<String>?>(null) }
    val expanded = expandedOverride ?: settings.unfolded
    fun updateExpanded(next: Set<String>) {
        expandedOverride = next
        onUnfoldedChange(next)
    }
    val groups = remember(pool, query) { pool.listGroups(query) }
    val choices = remember(pool, settings, liveRuntime?.selectors, liveRuntime?.automatic, liveRuntime?.reachable) {
        pool.listChoices(settings, liveRuntime)
    }
    val listState = rememberLazyListState()
    var locate by remember { mutableStateOf<PolicyLocation?>(null) }
    var testingGroup by rememberSaveable { mutableStateOf<String?>(null) }
    // Results from the latest isolated test batch win until the next batch starts.
    val samples = remember(liveRuntime?.pool) { mutableStateMapOf<String, Long>() }
    LaunchedEffect(testing) { if (!testing) testingGroup = null }
    LaunchedEffect(requestedCountry) {
        if (requestedCountry != null) {
            val tag = countrySelector(requestedCountry)
            query = ""
            if (tag !in expanded) updateExpanded(expanded + tag)
            locate = PolicyLocation(tag)
        }
    }
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { listState.animateScrollToItem(0) }
    }

    fun test(group: PolicyGroup, member: String? = null) {
        val targets = pool.testTargets(member?.let(::listOf) ?: group.members, choices)
        if (targets.isEmpty()) return
        testingGroup = group.tag.takeIf { member == null }
        val now = System.currentTimeMillis()
        if (runtime != null) targets.forEach { samples[it.id] = now }
        onTest(targets)
    }

    GroupListLayout(
        title = "策略组", query = query, placeholder = "搜索策略组、地区代码、节点或来源",
        onQueryChange = {
            query = it
            locate = null
            listState.requestScrollToItem(0)
        },
        onBack = onBack, filterLabel = "来源", filtered = filtered, onFilter = onFilter
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = policyColumns(maxWidth.value - 20f, LocalDensity.current.fontScale)
            val statusCount = if (runtime == null) 0 else 1
            LaunchedEffect(locate, groups, columns, expanded, statusCount) {
                val target = locate ?: return@LaunchedEffect
                val index = groups.itemIndex(target.header, target.member, expanded, columns)
                    ?: return@LaunchedEffect
                listState.animateScrollToItem(index + statusCount, -target.inset)
                locate = null
            }
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomContentPadding + 8.dp)
            ) {
                if (runtime != null) item(key = "status") {
                    PolicySessionStatus(runtime, available.nodes.size, onApply)
                }
                if (groups.isEmpty()) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        if (isLoading) CircularProgressIndicator() else Text(when {
                            query.isNotBlank() -> "没有匹配的策略组或节点"
                            noSources -> "请点击右上角“来源”选择来源"
                            else -> "暂无可用节点"
                        })
                    }
                }
                for (group in groups) {
                    val tag = group.tag
                    val open = tag in expanded
                    val selected = choices[tag]
                    val autoExit = if (group.countryCode != null && selected == "$tag-auto") choices[selected] else null
                    val canTest = !testing && liveRuntime?.reachable != false
                    stickyHeader(key = tag, contentType = "policy-header") { index ->
                        val pinned by remember(index) { derivedStateOf { listState.firstVisibleItemIndex > index } }
                        PolicyHeader(
                            group = group, expanded = open, pinned = pinned,
                            selectedName = if (autoExit == null) pool.memberName(selected)
                                else "自动选择 · ${pool.memberName(autoExit)}",
                            testing = testing && testingGroup == tag, canTest = canTest,
                            active = choices[GLOBAL_SELECTOR] == tag,
                            onSelectCountry = { onSelect(pool.path(GLOBAL_SELECTOR, tag)) },
                            onToggle = {
                                if (pinned) listState.requestScrollToItem(index)
                                updateExpanded(if (open) expanded - tag else expanded + tag)
                            },
                            onLocate = {
                                val member = autoExit ?: selected
                                if (member !in group.members) query = ""
                                val height = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == tag }?.size
                                locate = PolicyLocation(tag, member, height ?: 0)
                            },
                            onTest = { test(group) }
                        )
                    }
                    if (!open) continue
                    val rows = group.rowCount(columns)
                    items(rows, key = { "$tag/$it" }, contentType = { "policy-row" }) { index ->
                        val last = index == rows - 1
                        val bottom = if (last) 24.dp else 0.dp
                        Row(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(0.dp, 0.dp, bottom, bottom))
                                .padding(start = 10.dp, end = 10.dp, bottom = if (last) 10.dp else 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            repeat(columns) { column ->
                                val member = group.members.getOrNull(index * columns + column)
                                if (member == null) {
                                    Spacer(Modifier.weight(1f))
                                    return@repeat
                                }
                                val node = pool.selectedNode(member, choices)
                                val result = results[node?.id]
                                val delay = when {
                                    node == null -> null
                                    liveRuntime == null -> (result?.urlTestLatency ?: node.urlTestLatency).takeUnless { it == -1 }
                                    !liveRuntime.reachable -> null
                                    result != null && result.lastTestStage == ManualGroupTestStage.URL_TEST.name &&
                                        result.updatedAt >= (samples[node.id] ?: Long.MAX_VALUE) -> result.urlTestLatency
                                    node.outboundTag in liveRuntime.unavailable -> -2
                                    else -> liveRuntime.delays[node.outboundTag]
                                }
                                val child = pool.groups[member]
                                val type = if (child != null) {
                                    val leaf = pool.memberName(node?.outboundTag)
                                    if (leaf == null) child.typeLabel else "${child.typeLabel}($leaf)"
                                } else node?.nodeListProtocolLabel().orEmpty()
                                PolicyMemberCard(
                                    modifier = Modifier.weight(1f),
                                    name = pool.memberName(member).orEmpty(),
                                    type = type,
                                    iconTag = member.takeIf { child != null },
                                    isSelected = selected == member, delay = delay, testing = node?.id in testingNodes,
                                    canTest = canTest, onSelect = { onSelect(pool.path(tag, member)) },
                                    onTest = { test(group, member) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class PolicyLocation(val header: String, val member: String? = null, val inset: Int = 0)

@Composable
private fun PolicySessionStatus(runtime: PolicyRuntime, availableCount: Int, onApply: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
        Text(
            if (!runtime.reachable) "暂时无法读取内核状态"
            else "GLOBAL · 默认出口  ${runtime.exit()?.getDisplayName() ?: "等待内核选择"}",
            style = MaterialTheme.typography.titleSmall
        )
        if (runtime.activeExits.isNotEmpty()) {
            val names = runtime.activeExits.mapNotNull { runtime.pool.nodes[it]?.getDisplayName() }
            Text("活跃出口  ${names.joinToString("、")}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (runtime.pending) {
            Text("正在使用已加载的配置。新配置有 $availableCount 个有效节点。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onApply, enabled = availableCount > 0) {
                Text(if (availableCount == 0) "无可用节点，暂不能应用" else "重建连接并应用")
            }
        }
    }
}
