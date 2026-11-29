package io.github.HanJason233.chimera.feature.nodegrouping.ui

import io.github.HanJason233.chimera.feature.nodegrouping.data.SubscriptionGroupNodeImportResult
import io.github.HanJason233.chimera.feature.nodegrouping.data.LocalGroupNodeEditResult
import io.github.HanJason233.chimera.feature.nodegrouping.data.LocalGroupNodeDeleteResult
import io.github.HanJason233.chimera.feature.nodegrouping.data.SubscriptionNodeDeleteResult

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.HanJason233.chimera.data.model.Node
import io.github.HanJason233.chimera.data.model.NodeSource
import io.github.HanJason233.chimera.viewmodel.MainViewModel

/** 仓库源详情页面的状态绑定入口。 */
@Composable
internal fun SubscriptionGroupingDestination(
    viewModel: MainViewModel,
    onNodeSelected: (Node) -> Unit,
    onBack: () -> Unit,
    showBackNavigation: Boolean = true,
    bottomContentPadding: Dp = 16.dp,
    nodesOverride: List<Node>? = null,
    screenTitle: String = "仓库源",
    importTargetGroupId: String? = null
) {
    val viewModelNodes by viewModel.nodes.collectAsStateWithLifecycle()
    val resultSortMode by viewModel.lastTestResultSortMode.collectAsStateWithLifecycle()
    val sourceNodes = nodesOverride ?: viewModelNodes
    val nodes = sourceNodes
    val selectedNodeId by viewModel.selectedNodeId.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val testingNodeIds by viewModel.testingNodeIds.collectAsStateWithLifecycle()
    val speedTestProgress by viewModel.speedTestProgress.collectAsStateWithLifecycle()
    val testResults by viewModel.allNodeTestResults.collectAsStateWithLifecycle()
    val testResultDisplaySelection by
        viewModel.nodeTestResultDisplaySelection.collectAsStateWithLifecycle()
    val skinSettings by viewModel.skinSettings.collectAsStateWithLifecycle()
    val nodeDisplaySettings = skinSettings.nodeDisplaySettings
    val protocolCoreSettings by
        viewModel.protocolCoreSettings.collectAsStateWithLifecycle()
    val onImportNodeUris: ((String, (String, Boolean) -> Unit) -> Unit)? =
        importTargetGroupId?.let { groupId ->
            { input, onComplete ->
                viewModel.importNodeUrisIntoSubscriptionGroup(groupId, input) { result, count ->
                    val (message, shouldClose) = when (result) {
                        SubscriptionGroupNodeImportResult.IMPORTED ->
                            "已导入 $count 个节点" to true
                        SubscriptionGroupNodeImportResult.ALREADY_EXISTS ->
                            "这些节点已在当前分组中" to true
                        SubscriptionGroupNodeImportResult.INVALID ->
                            "未找到可导入节点，请粘贴有效的节点 URI" to false
                        SubscriptionGroupNodeImportResult.NOT_FOUND ->
                            "当前分组不存在" to false
                    }
                    onComplete(message, shouldClose)
                }
            }
        }
    val onUpdateLocalNode:
        ((Node, String, String, (String, Boolean) -> Unit) -> Unit)? =
        importTargetGroupId?.let { groupId ->
            { node, name, rawLink, onComplete ->
                viewModel.updateLocalGroupNode(groupId, node.id, name, rawLink) { result ->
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
                    ?: importTargetGroupId
                if (groupId == null) {
                    onComplete("节点来源不存在", false)
                } else {
                    viewModel.deleteLocalGroupNode(groupId, node.id) { result ->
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
                viewModel.deleteSubscriptionNode(node) { result ->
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
        selectedNodeId = selectedNodeId,
        isTesting = isTesting,
        testProgress = speedTestProgress,
        testResults = testResults,
        displayedTestStage = testResultDisplaySelection.stage,
        testingNodeIds = testingNodeIds,
        nodeDisplaySettings = nodeDisplaySettings,
        protocolCoreSettings = protocolCoreSettings,
        onRunManualGroupTest = { stage ->
            viewModel.runManualGroupTest(sourceNodes, stage)
        },
        onRunManualNodeTest = { node, stage ->
            viewModel.runManualGroupTest(listOf(node), stage)
        },
        onSortByTestResults = {
            viewModel.sortNodesByTestResults(
                nodes = sourceNodes,
                mode = resultSortMode,
                groupId = importTargetGroupId
            )
        },
        onClearTestResults = { groupNodes, onComplete ->
            viewModel.clearNodeTestResults(groupNodes, onComplete)
        },
        onNodeSelected = onNodeSelected,
        onBack = onBack,
        showBackNavigation = showBackNavigation,
        bottomContentPadding = bottomContentPadding,
        screenTitle = screenTitle,
        onImportNodeUris = onImportNodeUris,
        onUpdateNode = onUpdateLocalNode,
        onDeleteNode = onDeleteNode,
        onDeleteNodes = onDeleteNodes
    )
}
