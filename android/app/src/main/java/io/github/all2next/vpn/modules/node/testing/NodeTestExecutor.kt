package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.testing.latency.LatencyResult
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.modules.node.testing.latency.LatencyTester

/** 执行 TCPing 和 URL 测试并保存测试结果。 */
internal class NodeTestExecutor(
    private val applicationContext: android.content.Context,
    private val resultsStore: NodeTestResultsStore,
    private val latencyTester: LatencyTester,
    private val hysteriaUpMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val hysteriaDownMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val protocolCoreSettings: kotlinx.coroutines.flow.StateFlow<ProtocolCoreSettings>,
    private val onNodeTestingChanged: (String, Boolean) -> Unit,
) {
    internal suspend fun runUrlTestNodes(
        nodes: List<Node>,
        concurrency: Int,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long,
        targetUrl: String,
        fallbackUrl: String,
        onSample: suspend (LatencyResult) -> Unit = {},
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): List<LatencyResult> = withUrlBatch(nodes) {
        sampleBatch(nodes, concurrency, warmupTimeoutMs, measurementTimeoutMs, targetUrl, fallbackUrl, onSample, onProgress)
    }

    suspend fun <T> withUrlBatch(nodes: List<Node>, block: suspend () -> T): T {
        require(nodes.isNotEmpty())
        try {
            io.github.all2next.vpn.modules.node.testing.latency.UrlTestManager.start(
                applicationContext, nodes, hysteriaUpMbps.value, hysteriaDownMbps.value, protocolCoreSettings.value
            )
            return block()
        } finally {
            withContext(NonCancellable) { io.github.all2next.vpn.modules.node.testing.latency.UrlTestManager.stop() }
        }
    }

    internal suspend fun sampleBatch(
        nodes: List<Node>,
        concurrency: Int,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long,
        targetUrl: String,
        fallbackUrl: String,
        onSample: suspend (LatencyResult) -> Unit = {},
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): List<LatencyResult> {
        val testedResults = latencyTester.urlTestAllNodes(
            nodes = nodes,
            targetUrl = targetUrl,
            fallbackUrl = fallbackUrl,
            warmupTimeoutMs = warmupTimeoutMs,
            measurementTimeoutMs = measurementTimeoutMs,
            concurrency = concurrency,
            onProgress = onProgress,
            onNodeTestingChanged = onNodeTestingChanged,
            onNodeResult = { result ->
                persistUrlTestResult(result)
                onSample(result)
            }
        )
        return testedResults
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

    internal suspend fun testTcping(
        currentNodes: List<Node>,
        concurrency: Int,
        timeoutMs: Long,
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
                resultsStore.updateTcping(result, System.currentTimeMillis())
            }
        )
        Log.d("NodeTestExecutor", "Got ${results.size} test results")

        return results
    }
}
