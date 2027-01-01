package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.node.api.NodeTestResultDisplaySelection
import io.github.all2next.vpn.modules.subscription.api.LocalGroupNodeEditResult
import io.github.all2next.vpn.modules.subscription.api.LocalGroupNodeDeleteResult
import io.github.all2next.vpn.modules.subscription.api.SubscriptionNodeDeleteResult

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.ManualGroupTestStage

/** 节点源详情页面的状态绑定入口。 */
@Composable
internal fun SubscriptionGroupingDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onNodeSelected: (Node) -> Unit,
    onBack: () -> Unit,
    showBackNavigation: Boolean = true,
    bottomContentPadding: Dp = 16.dp,
    nodesOverride: List<Node>? = null,
    targetNodeId: String?,
    onTargetHandled: () -> Unit,
    screenTitle: String = "节点源",
    groupKey: NodeGroupKey? = null,
    groupName: String = screenTitle,
    onUrlTestSelected: () -> Unit = {},
    onImport: (() -> Unit)? = null,
    personalGroupId: String? = null
) {
    val viewModelNodes by screenState.nodes.collectAsStateWithLifecycle()
    val runtime by screenState.runtime.collectAsStateWithLifecycle()
    val settings by screenState.connectionSettings.collectAsStateWithLifecycle()
    val resultSortMode by screenState.lastTestResultSortMode.collectAsStateWithLifecycle()
    val sourceNodes = nodesOverride ?: viewModelNodes
    val nodes = sourceNodes
    val connectionGroup = groupKey?.let { ConnectionGroup(it, groupName, sourceNodes) }
    val runtimeValue = runtime
    val liveRuntime = if (connectionGroup != null) {
        runtimeValue?.takeIf {
            it.pool.group == groupKey && it.pool.nodes.isNotEmpty()
        }
    } else {
        null
    }
    val live = liveRuntime != null
    val automatic = liveRuntime?.automatic ?: settings.isAutomatic(groupKey)
    val automaticExitTag = liveRuntime?.automaticExit
    val automaticExitNode = if (liveRuntime != null) {
        automaticExitTag?.let(liveRuntime.pool.nodes::get)
    } else {
        null
    }
    val manualExitNode = when {
        liveRuntime != null && !automatic -> liveRuntime.exit()
        !live && !automatic -> connectionGroup?.nodeById(settings.manualNodeId(groupKey))
        else -> null
    }
    val exitNode = liveRuntime?.exit() ?: manualExitNode
    val selectedNodeId by screenState.selectedNodeId.collectAsStateWithLifecycle()
    val effectiveSelectedNodeId = when {
        connectionGroup == null -> selectedNodeId
        automatic -> null
        live -> manualExitNode?.id
        else -> settings.manualNodeId(groupKey)
    }
    val urlTestState = connectionGroup?.takeIf { sourceNodes.isNotEmpty() }?.let {
        UrlTestCardState(
            selected = automatic,
            actualNodeName = when {
                live && automaticExitNode != null ->
                    "自动 · ${automaticExitNode.getDisplayName()}"
                live -> "等待内核选择"
                else -> "自动选择"
            },
            delay = liveRuntime?.delayForNodeTag(automaticExitTag),
            templateNode = automaticExitNode ?: manualExitNode ?: sourceNodes.firstOrNull()
        )
    }
    val isTesting by screenState.isTesting.collectAsStateWithLifecycle()
    val testingNodeIds by screenState.testingNodeIds.collectAsStateWithLifecycle()
    val speedTestProgress by screenState.speedTestProgress.collectAsStateWithLifecycle()
    val testResults by screenState.allNodeTestResults.collectAsStateWithLifecycle()
    val testResultDisplaySelection: NodeTestResultDisplaySelection by
        screenState.nodeTestResultDisplaySelection.collectAsStateWithLifecycle()
    val skinSettings by screenState.skinSettings.collectAsStateWithLifecycle()
    val nodeDisplaySettings = skinSettings.nodeDisplaySettings
    val onUpdateLocalNode:
        ((Node, String, String, (String, Boolean) -> Unit) -> Unit)? =
        personalGroupId?.let { groupId ->
            { node, name, rawLink, onComplete ->
                screenState.updateLocalGroupNode(groupId, node.id, name, rawLink) { result ->
                    val (message, shouldClose) = when (result) {
                        LocalGroupNodeEditResult.UPDATED -> "节点已更新" to true
                        LocalGroupNodeEditResult.INVALID ->
                            "节点 URI 无效或与当前内核不兼容" to false
                        LocalGroupNodeEditResult.NOT_FOUND -> "节点不存在" to false
                    }
                    onComplete(message, shouldClose)
                }
            }
        }
    val onDeleteNode: (Node, (String, Boolean) -> Unit) -> Unit = { node, onComplete ->
        when (node.source) {
            NodeSource.LOCAL_GROUP -> {
                val groupId = node.subscriptionSourceId
                    ?.takeIf(String::isNotBlank)
                    ?: personalGroupId
                if (groupId == null) {
                    onComplete("节点来源不存在", false)
                } else {
                    screenState.deleteLocalGroupNode(groupId, node.id) { result ->
                        val (message, success) = when (result) {
                            LocalGroupNodeDeleteResult.DELETED ->
                                "节点已删除" to true
                            LocalGroupNodeDeleteResult.NOT_FOUND ->
                                "节点不存在" to false
                            LocalGroupNodeDeleteResult.IN_USE ->
                                "当前正在使用该节点，无法删除" to false
                        }
                        onComplete(message, success)
                    }
                }
            }
            NodeSource.SUBSCRIPTION -> {
                screenState.deleteSubscriptionNode(node) { result ->
                    val (message, success) = when (result) {
                        SubscriptionNodeDeleteResult.DELETED ->
                            "节点已删除" to true
                        SubscriptionNodeDeleteResult.NOT_FOUND ->
                            "节点不存在或已更新" to false
                        SubscriptionNodeDeleteResult.IN_USE ->
                            "当前正在使用该节点，无法删除" to false
                    }
                    onComplete(message, success)
                }
            }
        }
    }
    val onDeleteNodes: (List<Node>, (String, Boolean) -> Unit) -> Unit =
        { nodesToDelete, onComplete ->
            val uniqueNodes = nodesToDelete.distinctBy(Node::id)
            var deletedCount = 0
            var failedCount = 0

            fun deleteNext(index: Int) {
                if (index >= uniqueNodes.size) {
                    val detail = if (failedCount > 0) {
                        "，$failedCount 条未删除（可能正在使用或已不存在）"
                    } else {
                        ""
                    }
                    onComplete(
                        "已删除 $deletedCount 条不合格线路$detail",
                        deletedCount > 0 || failedCount == 0
                    )
                    return
                }

                onDeleteNode(uniqueNodes[index]) { _, success ->
                    if (success) deletedCount++ else failedCount++
                    deleteNext(index + 1)
                }
            }

            deleteNext(0)
        }

    SubscriptionGroupingScreen(
        nodes = nodes,
        selectedNodeId = effectiveSelectedNodeId,
        targetNodeId = targetNodeId,
        onTargetHandled = onTargetHandled,
        isTesting = isTesting,
        testProgress = speedTestProgress,
        testResults = testResults,
        displayedTestStage = testResultDisplaySelection.stage,
        testingNodeIds = testingNodeIds,
        nodeDisplaySettings = nodeDisplaySettings,
        onStopTest = { screenState.cancelTests {} },
        onRunManualGroupTest = { stage ->
            screenState.runManualGroupTest(sourceNodes, stage)
        },
        onRunManualNodeTest = { node, stage ->
            screenState.runManualGroupTest(listOf(node), stage)
        },
        onSortByTestResults = {
            screenState.sortNodesByTestResults(
                nodes = sourceNodes,
                mode = it ?: resultSortMode,
                groupId = personalGroupId
            )
        },
        onClearTestResults = { groupNodes, onComplete ->
            screenState.clearNodeTestResults(groupNodes, onComplete)
        },
        onNodeSelected = onNodeSelected,
        onBack = onBack,
        showBackNavigation = showBackNavigation,
        bottomContentPadding = bottomContentPadding,
        reselectEvents = reselectEvents,
        screenTitle = screenTitle,
        urlTest = urlTestState,
        onUrlTestSelected = onUrlTestSelected,
        onImport = onImport,
        onUpdateNode = onUpdateLocalNode,
        onDeleteNode = onDeleteNode,
        onDeleteNodes = onDeleteNodes,
        connectionHeader = if (connectionGroup != null) {
            {
                val selectedName = when {
                    live -> exitNode?.getDisplayName() ?: "等待内核状态"
                    automatic -> null
                    else -> exitNode?.getDisplayName() ?: sourceNodes.firstOrNull()?.getDisplayName()
                }
                ConnectionGroupHeader(
                    group = connectionGroup,
                    selectedName = selectedName,
                    expanded = true,
                    collapsible = false,
                    pinned = false,
                    testing = isTesting,
                    canTest = !isTesting && runtime?.reachable != false,
                    active = if (live) true else settings.selectedGroup == groupKey,
                    onSelectGroup = {
                        screenState.onConnectionSelected(ConnectionTarget(group = groupKey))
                    },
                    onToggle = {},
                    onLocate = {},
                    onTest = {
                        screenState.runManualGroupTest(sourceNodes, ManualGroupTestStage.URL_TEST)
                    }
                )
            }
        } else {
            {}
        }
    )
}
