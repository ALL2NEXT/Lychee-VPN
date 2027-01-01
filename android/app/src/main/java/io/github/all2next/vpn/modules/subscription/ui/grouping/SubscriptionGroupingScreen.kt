package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import io.github.all2next.vpn.shared.ui.AppDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.modules.node.api.NodeTestResult
import io.github.all2next.vpn.modules.node.api.UnlockTestState
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.modules.node.api.SpeedTestProgress
import kotlinx.coroutines.flow.Flow

@Composable
internal fun SubscriptionGroupingScreen(
    nodes: List<Node>,
    selectedNodeId: String?,
    targetNodeId: String?,
    onTargetHandled: () -> Unit,
    isTesting: Boolean,
    testProgress: SpeedTestProgress?,
    testResults: Map<String, NodeTestResult>,
    displayedTestStage: ManualGroupTestStage,
    testingNodeIds: Set<String>,
    nodeDisplaySettings: NodeDisplaySettings,
    onStopTest: () -> Unit,
    onRunManualGroupTest: (ManualGroupTestStage) -> Unit,
    onRunManualNodeTest: (Node, ManualGroupTestStage) -> Unit,
    onSortByTestResults: (NodeTestResultSortMode?) -> Unit,
    onClearTestResults: (List<Node>, (String, Boolean) -> Unit) -> Unit,
    onNodeSelected: (Node) -> Unit,
    onBack: () -> Unit,
    reselectEvents: Flow<Unit>,
    showBackNavigation: Boolean = true,
    bottomContentPadding: Dp = 16.dp,
    screenTitle: String = "节点源",
    urlTest: UrlTestCardState? = null,
    onUrlTestSelected: () -> Unit = {},
    connectionHeader: @Composable () -> Unit = {},
    onImport: (() -> Unit)? = null,
    onUpdateNode: ((Node, String, String, (String, Boolean) -> Unit) -> Unit)? = null,
    onDeleteNode: ((Node, (String, Boolean) -> Unit) -> Unit)? = null,
    onDeleteNodes: ((List<Node>, (String, Boolean) -> Unit) -> Unit)? = null
) {
    var isClosing by remember { mutableStateOf(false) }
    val canManageNodes = onUpdateNode != null && onDeleteNode != null
    val context = LocalContext.current
    var editingNode by remember { mutableStateOf<Node?>(null) }
    var editingNodeName by rememberSaveable { mutableStateOf("") }
    var editingNodeUri by rememberSaveable { mutableStateOf("") }
    var isManagingNodes by rememberSaveable { mutableStateOf(false) }
    val canDeleteNodes = onDeleteNode != null
    var manualTestMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var clearTestDataDialogVisible by rememberSaveable { mutableStateOf(false) }
    var isClearingTestData by rememberSaveable { mutableStateOf(false) }
    var unqualifiedDeleteDialogVisible by rememberSaveable { mutableStateOf(false) }
    var isDeletingUnqualifiedNodes by rememberSaveable { mutableStateOf(false) }
    var pendingUnqualifiedNodes by remember { mutableStateOf<List<Node>>(emptyList()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(targetNodeId, nodes, searchQuery, urlTest != null) {
        val id = targetNodeId ?: return@LaunchedEffect
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
            return@LaunchedEffect
        }
        val index = nodes.indexOfFirst { it.id == id }
        if (index >= 0) {
            listState.scrollToItem(index + if (urlTest != null) 1 else 0)
            onTargetHandled()
        }
    }
    val unqualifiedNodes = remember(nodes, testResults, displayedTestStage) {
        nodes.filter { node ->
            node.hasUnqualifiedLatestResult(
                result = testResults[node.id],
                fallbackStage = displayedTestStage
            )
        }
    }

    val handleBack = {
        if (!isClosing) {
            isClosing = true
            onBack()
        }
    }

    val handleNodeSelected: (Node) -> Unit = { node ->
        if (!isClosing) {
            isClosing = true
            onNodeSelected(node)
        }
    }

    AppScreenScaffold(
        title = screenTitle,
        subtitle = null,
        onBack = handleBack,
        backEnabled = !isClosing,
        showBackNavigation = showBackNavigation,
        titleStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold),
        actions = {
            Box {
                IconButton(
                    onClick = { manualTestMenuExpanded = true },
                    enabled = nodes.isNotEmpty() || canManageNodes
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "更多操作"
                    )
                }
                AppDropdownMenu(
                    expanded = manualTestMenuExpanded,
                    onDismissRequest = { manualTestMenuExpanded = false }
                ) {
                    if (onImport != null) {
                        DropdownMenuItem(
                            text = { Text("导入节点") },
                            onClick = {
                                manualTestMenuExpanded = false
                                onImport()
                            }
                        )
                        Divider()
                    }
                    DropdownMenuItem(
                        text = { Text(SpeedTestStage.TCPING.title) },
                        onClick = {
                            manualTestMenuExpanded = false
                            onRunManualGroupTest(ManualGroupTestStage.TCPING)
                        },
                        enabled = !isTesting
                    )
                    DropdownMenuItem(
                        text = { Text("204 链路测试") },
                        onClick = {
                            manualTestMenuExpanded = false
                            onRunManualGroupTest(ManualGroupTestStage.URL_TEST)
                        },
                        enabled = !isTesting
                    )
                    DropdownMenuItem(
                        text = { Text("带宽测速") },
                        onClick = {
                            manualTestMenuExpanded = false
                            onRunManualGroupTest(ManualGroupTestStage.BANDWIDTH)
                        },
                        enabled = !isTesting
                    )
                    DropdownMenuItem(
                        text = { Text("解锁测试") },
                        onClick = {
                            manualTestMenuExpanded = false
                            onRunManualGroupTest(ManualGroupTestStage.IP_QUALITY)
                        },
                        enabled = !isTesting
                    )
                    Divider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                "清理测试数据",
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            manualTestMenuExpanded = false
                            clearTestDataDialogVisible = true
                        },
                        enabled = !isTesting
                    )
                    Divider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                "删除不合格线路",
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            manualTestMenuExpanded = false
                            pendingUnqualifiedNodes = unqualifiedNodes
                            unqualifiedDeleteDialogVisible = true
                        },
                        enabled = !isDeletingUnqualifiedNodes &&
                            onDeleteNodes != null && unqualifiedNodes.isNotEmpty()
                    )
                    Divider()
                    for ((label, mode) in listOf(
                        SpeedTestStage.TCPING.title to NodeTestResultSortMode.TCPING_LATENCY,
                        "204 延迟" to NodeTestResultSortMode.URL_TEST_LATENCY,
                    )) {
                        DropdownMenuItem(
                            text = { Text("按${label}排序") },
                            onClick = {
                                manualTestMenuExpanded = false
                                onSortByTestResults(mode)
                            },
                            enabled = nodes.isNotEmpty()
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("按照测试结果排序") },
                        onClick = {
                            manualTestMenuExpanded = false
                            onSortByTestResults(null)
                        },
                        enabled = nodes.isNotEmpty()
                    )
                }
            }
        },
        contentPadding = PaddingValues(horizontal = 16.dp),
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            GroupSearchField(searchQuery, "搜索节点名称或服务器地址") {
                if (targetNodeId != null) onTargetHandled()
                searchQuery = it
            }
            connectionHeader()
            testProgress?.takeIf { it.isManualGroupTest }?.let { progress ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val count = if (progress.total > 0) "  ${progress.completed} / ${progress.total}" else ""
                    Text("${progress.stage}$count", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onStopTest) { Text("停止测试") }
                }
            }
            Spacer(Modifier.height(14.dp))
            NodeListContent(
                listState = listState,
                nodes = nodes,
                searchQuery = searchQuery,
                testResults = testResults,
                testStage = displayedTestStage,
                testingNodeIds = testingNodeIds,
                selectedNodeId = selectedNodeId,
                isTesting = isTesting,
                nodeDisplaySettings = nodeDisplaySettings,
                urlTest = urlTest,
                onUrlTestSelected = onUrlTestSelected,
                onNodeSelected = handleNodeSelected,
                onRunManualNodeTest = onRunManualNodeTest,
                onShareNode = { node ->
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, node.rawLink)
                    }
                    context.startActivity(Intent.createChooser(sendIntent, "分享节点链接"))
                },
                interactionEnabled = !isClosing,
                canStartTest = !isTesting && !isClosing,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents,
                canManageNodes = canManageNodes,
                canDeleteNodes = canDeleteNodes,
                onEditNode = { node ->
                    editingNode = node
                    editingNodeName = node.name
                    editingNodeUri = node.rawLink
                },
                onDeleteNode = { node ->
                    if (!isManagingNodes) {
                        isManagingNodes = true
                        onDeleteNode?.invoke(node) { message, _ ->
                            isManagingNodes = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            )
        }
    }

    if (clearTestDataDialogVisible) {
        AppAlertDialog(
            onDismissRequest = {
                if (!isClearingTestData) clearTestDataDialogVisible = false
            },
            title = { Text("清理测试数据？") },
            text = {
                Text(
                    "将清除当前列表中 ${nodes.size} 个节点的 入口、204 链路、带宽和解锁结果。"
                )
            },
            dismissButton = {
                DialogAction(
                    onClick = { clearTestDataDialogVisible = false },
                    enabled = !isClearingTestData
                ) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    onClick = {
                        isClearingTestData = true
                        onClearTestResults(nodes) { message, success ->
                            isClearingTestData = false
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            if (success) clearTestDataDialogVisible = false
                        }
                    },
                    enabled = !isClearingTestData
                ) {
                    if (isClearingTestData) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Text("清理")
                    }
                }
            }
        )
    }

    if (unqualifiedDeleteDialogVisible) {
        AppAlertDialog(
            onDismissRequest = {
                if (!isDeletingUnqualifiedNodes) {
                    unqualifiedDeleteDialogVisible = false
                    pendingUnqualifiedNodes = emptyList()
                }
            },
            title = { Text("删除不合格线路？") },
            text = {
                Text(
                    "将从当前列表删除 ${pendingUnqualifiedNodes.size} 条线路。按每条线路最近一次测试结果判定：204 链路测试、带宽测速失败，或解锁测试没有成功项的线路会被删除；未测试或结果不明确的线路会保留。"
                )
            },
            dismissButton = {
                DialogAction(
                    onClick = {
                        unqualifiedDeleteDialogVisible = false
                        pendingUnqualifiedNodes = emptyList()
                    },
                    enabled = !isDeletingUnqualifiedNodes
                ) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    destructive = true,
                    onClick = {
                        val deleteNodes = onDeleteNodes ?: return@DialogAction
                        isDeletingUnqualifiedNodes = true
                        deleteNodes(pendingUnqualifiedNodes) { message, success ->
                            isDeletingUnqualifiedNodes = false
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            if (success) {
                                unqualifiedDeleteDialogVisible = false
                                pendingUnqualifiedNodes = emptyList()
                            }
                        }
                    },
                    enabled = !isDeletingUnqualifiedNodes && pendingUnqualifiedNodes.isNotEmpty()
                ) {
                    if (isDeletingUnqualifiedNodes) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Text("删除")
                    }
                }
            }
        )
    }

    editingNode?.let { node ->
        if (onUpdateNode != null) {
            AppAlertDialog(
                onDismissRequest = { if (!isManagingNodes) editingNode = null },
                title = { Text("编辑节点") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = editingNodeName,
                            onValueChange = { editingNodeName = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("节点名称") },
                            enabled = !isManagingNodes
                        )
                        OutlinedTextField(
                            value = editingNodeUri,
                            onValueChange = { editingNodeUri = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 6,
                            label = { Text("节点 URI") },
                            enabled = !isManagingNodes
                        )
                    }
                },
                dismissButton = {
                    DialogAction(
                        onClick = { editingNode = null },
                        enabled = !isManagingNodes
                    ) {
                        Text("取消")
                    }
                },
                confirmButton = {
                    DialogAction(
                        onClick = {
                            isManagingNodes = true
                            onUpdateNode(node, editingNodeName, editingNodeUri) { message, success ->
                                isManagingNodes = false
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                if (success) editingNode = null
                            }
                        },
                        enabled = editingNodeName.isNotBlank() && !isManagingNodes
                    ) {
                        if (isManagingNodes) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Text("保存")
                        }
                    }
                }
            )
        }
    }

}

private fun Node.hasUnqualifiedLatestResult(
    result: NodeTestResult?,
    fallbackStage: ManualGroupTestStage
): Boolean {
    val latestStage = result?.lastTestStage
        ?.let { saved -> ManualGroupTestStage.entries.find { it.name == saved } ?: return false }
        ?: fallbackStage

    return when (latestStage) {
        ManualGroupTestStage.TCPING -> false

        ManualGroupTestStage.URL_TEST -> {
            val latency = result?.urlTestLatency?.takeIf { it != -1 }
                ?: if (result == null) urlTestLatency.takeIf { it != -1 } else null
            latency != null && latency < 0
        }

        ManualGroupTestStage.BANDWIDTH ->
            result?.let {
                it.lastTestStage == ManualGroupTestStage.BANDWIDTH.name &&
                    it.downloadMbps <= 0f
            } == true

        ManualGroupTestStage.IP_QUALITY -> {
            val results = result?.unlockTests?.items.orEmpty()
            results.isNotEmpty() && results.none { it.state == UnlockTestState.UNLOCKED }
        }
    }
}

@Composable
private fun NodeListContent(
    listState: LazyListState,
    nodes: List<Node>,
    searchQuery: String,
    testResults: Map<String, NodeTestResult>,
    testStage: ManualGroupTestStage,
    testingNodeIds: Set<String>,
    selectedNodeId: String?,
    isTesting: Boolean,
    nodeDisplaySettings: NodeDisplaySettings,
    urlTest: UrlTestCardState?,
    onUrlTestSelected: () -> Unit,
    onNodeSelected: (Node) -> Unit,
    onRunManualNodeTest: (Node, ManualGroupTestStage) -> Unit,
    onShareNode: (Node) -> Unit,
    interactionEnabled: Boolean,
    canStartTest: Boolean,
    bottomContentPadding: Dp,
    reselectEvents: Flow<Unit>,
    canManageNodes: Boolean,
    canDeleteNodes: Boolean,
    onEditNode: (Node) -> Unit,
    onDeleteNode: (Node) -> Unit
) {
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { listState.animateScrollToItem(0) }
    }

    val normalizedSearchQuery = searchQuery.trim()
    val virtualUrlTestNode = remember(urlTest) { urlTest?.toVirtualNode() }
    val visibleNodes = remember(nodes, normalizedSearchQuery) {
        if (normalizedSearchQuery.isEmpty()) {
            nodes
        } else {
            nodes.filter { node ->
                node.name.contains(normalizedSearchQuery, ignoreCase = true) ||
                    node.getDisplayName().contains(normalizedSearchQuery, ignoreCase = true) ||
                    node.server.contains(normalizedSearchQuery, ignoreCase = true) ||
                    node.type.protocol.contains(normalizedSearchQuery, ignoreCase = true) ||
                    node.subscriptionSourceName.orEmpty()
                        .contains(normalizedSearchQuery, ignoreCase = true)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        when {
            visibleNodes.isEmpty() && virtualUrlTestNode == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (normalizedSearchQuery.isNotEmpty()) {
                            "没有匹配的节点"
                        } else {
                            "暂无可用节点"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 16.sp
                    )
                }
            }

            else -> {
                Box(
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            bottom = bottomContentPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        val virtualOffset = if (virtualUrlTestNode != null) 1 else 0
                        val totalItems = visibleNodes.size + virtualOffset
                        if (virtualUrlTestNode != null && urlTest != null) {
                            item(key = "virtual-url-test") {
                                GroupListItem(0, totalItems, urlTest.selected) {
                                    NodeListItem(
                                        node = virtualUrlTestNode,
                                        isSelected = urlTest.selected,
                                        enabled = interactionEnabled,
                                        displaySettings = nodeDisplaySettings,
                                        descriptionOverride = urlTest.actualNodeName
                                            ?: "自动选择",
                                        testResult = null,
                                        testStage = ManualGroupTestStage.URL_TEST,
                                        isTestRunning = false,
                                        canStartTest = false,
                                        onTest = null,
                                        onShare = null,
                                        onEdit = null,
                                        onDelete = null,
                                        onClick = onUrlTestSelected
                                    )
                                }
                            }
                        }
                        if (visibleNodes.isEmpty()) item(key = "empty-search-result") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "没有匹配的节点",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 16.sp
                                )
                            }
                        }
                        itemsIndexed(
                            items = visibleNodes,
                            key = { _, node -> node.id }
                        ) { index, node ->
                            val selected = node.id == selectedNodeId
                            GroupListItem(index + virtualOffset, totalItems, selected) {
                                NodeListItem(
                                    node = node,
                                    isSelected = selected,
                                    enabled = interactionEnabled,
                                    displaySettings = nodeDisplaySettings,
                                    testResult = testResults[node.id],
                                    testStage = testStage,
                                    isTestRunning = isTesting &&
                                        node.id in testingNodeIds,
                                    canStartTest = canStartTest,
                                    onTest = { stage -> onRunManualNodeTest(node, stage) },
                                    onShare = if (node.subscriptionSourceId.isNullOrBlank()) {
                                        { onShareNode(node) }
                                    } else {
                                        null
                                    },
                                    onEdit = if (canManageNodes) {
                                        { onEditNode(node) }
                                    } else {
                                        null
                                    },
                                    onDelete = if (canDeleteNodes) {
                                        { onDeleteNode(node) }
                                    } else {
                                        null
                                    },
                                    onClick = { onNodeSelected(node) }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!interactionEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { }
            )
        }
    }
}

private const val VIRTUAL_URL_TEST_NODE_ID = "__virtual_urltest__"

internal fun UrlTestCardState.toVirtualNode(): Node {
    val template = templateNode ?: Node(
        id = VIRTUAL_URL_TEST_NODE_ID,
        name = "URLTest",
        type = NodeType.SOCKS,
        server = "127.0.0.1",
        port = 1,
        rawLink = "socks5://127.0.0.1:1#URLTest"
    )
    return template.copy(
        id = VIRTUAL_URL_TEST_NODE_ID,
        name = "URLTest",
        country = null,
        countryName = null,
        latency = -1,
        tcpingLatency = -1,
        urlTestLatency = delay ?: -1,
        isAvailable = true
    )
}
