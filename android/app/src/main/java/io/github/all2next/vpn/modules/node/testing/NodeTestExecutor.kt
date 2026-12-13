package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.testing.latency.LatencyResult
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import android.util.Log
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.modules.node.testing.latency.LatencyTester

/** 封装 TCPing、URL Test、超时清理和测试结果持久化等底层操作。 */
internal class NodeTestExecutor(
    private val applicationContext: android.content.Context,
    private val resultsStore: NodeTestResultsStore,
    private val repository: NodeRepository,
    private val selection: NodeSelectionPreferences,
    private val activeConnectionNode: kotlinx.coroutines.flow.StateFlow<Node?>,
    private val latencyTester: LatencyTester,
    private val tcpingConcurrency: kotlinx.coroutines.flow.StateFlow<Int>,
    private val tcpingTestTimeoutMs: kotlinx.coroutines.flow.StateFlow<Long>,
    private val hysteriaUpMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val hysteriaDownMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val protocolCoreSettings: kotlinx.coroutines.flow.StateFlow<ProtocolCoreSettings>,
    private val onNodeTestingChanged: (String, Boolean) -> Unit,
    private val _lastTestResultSortMode: kotlinx.coroutines.flow.MutableStateFlow<NodeTestResultSortMode>
) {
    internal suspend fun runUrlTestNodes(
        nodes: List<Node>,
        concurrency: Int,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long,
        targetUrl: String,
        fallbackUrl: String,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): List<LatencyResult> {
        val batch = io.github.all2next.vpn.modules.node.testing.latency.UrlTestManager.start(
            applicationContext, nodes, hysteriaUpMbps.value, hysteriaDownMbps.value,
            protocolCoreSettings.value
        ) ?: return emptyList()
        try {
            val testedResults = latencyTester.urlTestAllNodes(
                nodes = batch.nodes,
                targetUrl = targetUrl,
                fallbackUrl = fallbackUrl,
                warmupTimeoutMs = warmupTimeoutMs,
                measurementTimeoutMs = measurementTimeoutMs,
                concurrency = concurrency,
                onProgress = onProgress,
                onNodeTestingChanged = onNodeTestingChanged,
                onNodeResult = ::persistUrlTestResult
            )
            val testedById = testedResults.associateBy(LatencyResult::nodeId)
            val results = nodes.map { node ->
                testedById[node.id] ?: LatencyResult(
                    nodeId = node.id,
                    latency = -2,
                    isAvailable = false
                )
            }
            results.filter { it.nodeId !in testedById }.forEach { persistUrlTestResult(it) }
            Log.d("NodeTestExecutor", "Got ${results.size} URL test results")
            return results
        } finally {
            withContext(NonCancellable) { io.github.all2next.vpn.modules.node.testing.latency.UrlTestManager.stop() }
        }
    }

    private suspend fun persistUrlTestResult(result: LatencyResult) {
        val updatedRows = resultsStore.updateUrlTest(
            result,
            System.currentTimeMillis()
        )
        if (updatedRows != 1) {
            Log.w("NodeTestExecutor", "URL test result was not applied: ${result.nodeId}")
        }
    }

    internal suspend fun finishUrlTestResults(
        results: List<LatencyResult>,
        autoDeleteTimeoutNodes: Boolean,
        protectSelection: Boolean = false,
        rememberLastTestResultMode: Boolean = true
    ) {
        // 结果已在节点完成时写入；整批结束后只处理排序指标和自动删除。
        if (rememberLastTestResultMode) {
            _lastTestResultSortMode.value = NodeTestResultSortMode.URL_TEST_LATENCY
        }
        deleteTimedOutNodes(results, protectSelection = protectSelection, enabled = autoDeleteTimeoutNodes)
    }

    private suspend fun deleteTimedOutNodes(
        results: List<LatencyResult>,
        protectSelection: Boolean,
        enabled: Boolean
    ) {
        if (!enabled) return

        deleteNodes(results.filter { it.latency == -2 }.map { it.nodeId }, protectSelection)
    }

    internal suspend fun deleteNodes(nodeIds: List<String>, protectSelection: Boolean = false) {
        val connectedNodeId = activeConnectionNode.value?.id
        val selectedNodeId = selection.selectedNodeId.first()
        val deletableNodeIds = nodeIds.distinct().filterNot {
            it == connectedNodeId || (protectSelection && it == selectedNodeId)
        }
        if (deletableNodeIds.isEmpty()) return

        val deletedCount = repository.deleteNodes(deletableNodeIds)
        if (deletedCount == 0) return
        if (selectedNodeId != null && selectedNodeId in deletableNodeIds) {
            selection.setSelectedNodeId(null)
        }
    }

    internal suspend fun internalTestNodes(
        currentNodes: List<Node>,
        concurrency: Int = tcpingConcurrency.value,
        timeoutMs: Long = tcpingTestTimeoutMs.value,
        autoDeleteTimeoutNodes: Boolean,
        protectSelection: Boolean = false,
        rememberLastTestResultMode: Boolean = true,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): List<LatencyResult> {
        if (currentNodes.isEmpty()) return emptyList()

        Log.d("NodeTestExecutor", "Testing ${currentNodes.size} nodes")

        // 统一使用 Socket 测试 (直接连接节点服务器测试可达性)
        // 即使 VPN 运行中也可以工作，因为测试的是节点服务器本身
        val results = latencyTester.testAllNodes(
            nodes = currentNodes,
            timeoutMs = timeoutMs,
            concurrency = concurrency,
            onProgress = onProgress,
            onNodeTestingChanged = onNodeTestingChanged,
            onNodeResult = { result ->
                resultsStore.updateTcping(
            result,
                    System.currentTimeMillis()
                )
            }
        )
        Log.d("NodeTestExecutor", "Got ${results.size} test results")

        if (rememberLastTestResultMode) {
            _lastTestResultSortMode.value = NodeTestResultSortMode.TCPING_LATENCY
        }
        deleteTimedOutNodes(results, protectSelection = protectSelection, enabled = autoDeleteTimeoutNodes)
        return results
    }


}
