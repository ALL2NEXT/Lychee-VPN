package io.github.HanJason233.chimera.feature.node.testing.latency

import android.util.Log
import kotlinx.coroutines.*
import io.github.HanJason233.chimera.BuildConfig
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.UrlTestTargets
import io.github.HanJason233.chimera.shared.util.parallelMapOrdered
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * 节点延迟测试器
 * 支持 TCPing (Socket) 和 URL Test (native SOCKS HTTP)
 */
class LatencyTester {
    private val activeTcpingSockets = ConcurrentHashMap.newKeySet<Socket>()

    private val tag = "LatencyTester"

    /** 关闭进行中的 TCPing 连接，让批量测试能够立即响应取消。 */
    fun cancelActiveTests() {
        activeTcpingSockets.toList().forEach { socket ->
            runCatching { socket.close() }
        }
    }

    private inline fun debugNode(message: () -> String) {
        if (BuildConfig.DEBUG) Log.d(tag, message())
    }

    private fun reportProgress(
        completed: Int,
        total: Int,
        lastReportedAtNanos: java.util.concurrent.atomic.AtomicLong,
        callback: ((completed: Int, total: Int) -> Unit)?
    ) {
        if (callback == null) return
        val now = System.nanoTime()
        if (completed == total) {
            lastReportedAtNanos.set(now)
            callback(completed, total)
            return
        }
        val previous = lastReportedAtNanos.get()
        if (
            now - previous >= PROGRESS_INTERVAL_NANOS &&
            lastReportedAtNanos.compareAndSet(previous, now)
        ) {
            callback(completed, total)
        }
    }

    private data class UrlTestAttemptResult(
        val result: LatencyResult,
        val shouldRetry: Boolean
    )
    
    data class LatencyResult(
        val nodeId: String,
        val latency: Int,
        val isAvailable: Boolean
    )
    
    // ==================== TCPing (Socket) ====================
    
    /**
     * 测试单个节点 - Socket 连接测试
     * 如果连接成功或被拒绝(RST)，都视为网络连通
     */
    private suspend fun testNodeSimple(node: Node, timeoutMs: Long): LatencyResult {
        currentCoroutineContext().ensureActive()
        return try {
            debugNode { ">>> TCPing: ${node.name} (${node.server}:${node.port})" }
            
            val start = System.currentTimeMillis()
            val socket = Socket()
            activeTcpingSockets.add(socket)
            
            try {
                socket.connect(java.net.InetSocketAddress(node.server, node.port), timeoutMs.toInt())
                
                val elapsed = (System.currentTimeMillis() - start).toInt() 
                val finalLatency = if (elapsed < 1) 1 else elapsed
                
                debugNode { "<<< TCPing OK: ${node.name}, ${finalLatency}ms" }
                LatencyResult(node.id, finalLatency, true)
                
            } catch (e: java.net.ConnectException) {
                val elapsed = (System.currentTimeMillis() - start).toInt()
                val finalLatency = if (elapsed < 1) 1 else elapsed
                
                if (e.message?.contains("refused") == true) {
                    debugNode { "<<< TCPing REFUSED (Available): ${node.name}, ${finalLatency}ms" }
                    LatencyResult(node.id, finalLatency, true)
                } else {
                    throw e
                }
            } finally {
                activeTcpingSockets.remove(socket)
                runCatching { socket.close() }
            }
            
        } catch (e: java.net.SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            debugNode { "<<< TCPing TIMEOUT: ${node.name}" }
            LatencyResult(node.id, -2, false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            debugNode { "<<< TCPing FAILED: ${node.name}, error=${e.message}" }
            LatencyResult(node.id, -2, false)
        }
    }
    
    /**
     * 批量 TCPing - 并发执行
     */
    suspend fun testAllNodes(
        nodes: List<Node>,
        timeoutMs: Long = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.TCPING_TEST_TIMEOUT,
        concurrency: Int = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.TCPING_CONCURRENCY,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
        onNodeTestingChanged: ((nodeId: String, testing: Boolean) -> Unit)? = null,
        onNodeResult: (suspend (LatencyResult) -> Unit)? = null
    ): List<LatencyResult> = withContext(Dispatchers.IO) {
        Log.d(tag, "========== TCPing START: ${nodes.size} nodes ==========")
        
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val lastProgressAt = java.util.concurrent.atomic.AtomicLong(0L)
        val totalCount = nodes.size

        val results = parallelMapOrdered(nodes, concurrency) { node ->
            onNodeTestingChanged?.invoke(node.id, true)
            try {
                val result = testNodeSimple(node, timeoutMs.coerceAtLeast(500L))
                onNodeResult?.invoke(result)
                val current = completedCount.incrementAndGet()
                reportProgress(current, totalCount, lastProgressAt, onProgress)
                result
            } finally {
                onNodeTestingChanged?.invoke(node.id, false)
            }
        }
        Log.d(tag, "========== TCPing END: ${results.size} results ==========")
        results
    }
    
    // ==================== URL Test (native core) ====================
    
    companion object {
        private const val PROGRESS_INTERVAL_NANOS = 100_000_000L
    }
    
    /** Measures HTTP handshake through the selected native backend. */
    private suspend fun urlTestNodeOnce(
        node: Node,
        targetUrl: String,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long
    ): UrlTestAttemptResult {
        val probe = checkNotNull(
            UrlTestManager.testNode(node, targetUrl, warmupTimeoutMs, measurementTimeoutMs)
        ) {
            "Native probe batch has not started"
        }
        return UrlTestAttemptResult(LatencyResult(node.id, probe.delayMs, probe.delayMs > 0), probe.retryable)
    }

    private suspend fun urlTestNode(
        node: Node,
        targetUrl: String,
        fallbackUrl: String?,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long,
        retryCount: Int
    ): LatencyResult = withContext(Dispatchers.IO) {
        val primaryResult = urlTestNodeWithRetries(
            node, targetUrl, warmupTimeoutMs, measurementTimeoutMs, retryCount
        )
        if (primaryResult.result.isAvailable || !primaryResult.shouldRetry) {
            return@withContext primaryResult.result
        }

        val normalizedFallbackUrl = UrlTestTargets.normalizeOptional(fallbackUrl)
            ?.takeIf { it.isNotBlank() && it != targetUrl }
            ?: return@withContext primaryResult.result

        debugNode { "URL Test primary failed; trying backup target: ${node.name} (${node.id})" }
        urlTestNodeWithRetries(
            node, normalizedFallbackUrl, warmupTimeoutMs, measurementTimeoutMs, retryCount
        ).result
    }

    private suspend fun urlTestNodeWithRetries(
        node: Node,
        targetUrl: String,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long,
        retryCount: Int
    ): UrlTestAttemptResult {
        var lastAttempt = UrlTestAttemptResult(LatencyResult(node.id, -2, false), false)
        repeat(retryCount.coerceAtLeast(0) + 1) { attempt ->
            lastAttempt = urlTestNodeOnce(
                node, targetUrl, warmupTimeoutMs, measurementTimeoutMs
            )
            if (lastAttempt.result.isAvailable || !lastAttempt.shouldRetry) return lastAttempt
            if (attempt < retryCount) {
                debugNode { "URL Test retry ${attempt + 1}/$retryCount: ${node.name} (${node.id})" }
            }
        }
        return lastAttempt
    }
    
    /** Bounded concurrent probes; independent of the active VPN backend. */
    suspend fun urlTestAllNodes(
        nodes: List<Node>,
        targetUrl: String = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_URL,
        fallbackUrl: String? = "",
        warmupTimeoutMs: Long = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_WARMUP_TIMEOUT,
        measurementTimeoutMs: Long = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_MEASUREMENT_TIMEOUT,
        retryCount: Int = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_RETRY_COUNT,
        concurrency: Int = io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_CONCURRENCY,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
        onNodeTestingChanged: ((nodeId: String, testing: Boolean) -> Unit)? = null,
        onNodeResult: (suspend (LatencyResult) -> Unit)? = null
    ): List<LatencyResult> = withContext(Dispatchers.IO) {
        Log.d(tag, "========== URL Test START: ${nodes.size} nodes ==========")
        
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val lastProgressAt = java.util.concurrent.atomic.AtomicLong(0L)
        val totalCount = nodes.size
        val normalizedFallbackUrl = UrlTestTargets.normalizeOptional(fallbackUrl)
            ?.takeIf { it.isNotBlank() && it != targetUrl }

        val firstPass = parallelMapOrdered(nodes, concurrency) { node ->
            onNodeTestingChanged?.invoke(node.id, true)
            try {
                val result = urlTestNode(
                    node, targetUrl, normalizedFallbackUrl,
                    warmupTimeoutMs, measurementTimeoutMs, retryCount
                )
                onNodeResult?.invoke(result)
                val current = completedCount.incrementAndGet()
                reportProgress(current, totalCount, lastProgressAt, onProgress)
                result
            } finally {
                onNodeTestingChanged?.invoke(node.id, false)
            }
        }
        val firstPassById = firstPass.associateBy(LatencyResult::nodeId)
        val nodesById = nodes.associateBy(Node::id)
        val finalists = UrlTestSamplePolicy.selectFinalistIds(
            firstPass,
            io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_RECHECK_TOP_COUNT
        ).mapNotNull(nodesById::get)
        val rechecks = if (
            finalists.isEmpty() || io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_RECHECK_ATTEMPTS <= 0
        ) {
            emptyMap()
        } else {
            Log.d(tag, "URL Test rechecking ${finalists.size} finalists with warm connections")
            parallelMapOrdered(finalists, concurrency.coerceAtMost(finalists.size)) { node ->
                onNodeTestingChanged?.invoke(node.id, true)
                try {
                    val samples = buildList {
                        repeat(io.github.HanJason233.chimera.core.platform.configuration.AppConfig.URL_TEST_RECHECK_ATTEMPTS) {
                            add(
                                urlTestNode(
                                    node, targetUrl, normalizedFallbackUrl,
                                    warmupTimeoutMs, measurementTimeoutMs, retryCount
                                )
                            )
                        }
                    }
                    // 首轮结果与复测结果都逐节点发布，不等待其他节点完成。
                    val result = UrlTestSamplePolicy.stabilize(
                        listOf(firstPassById.getValue(node.id)),
                        mapOf(node.id to samples)
                    ).single()
                    onNodeResult?.invoke(result)
                    node.id to samples
                } finally {
                    onNodeTestingChanged?.invoke(node.id, false)
                }
            }.toMap()
        }
        val results = UrlTestSamplePolicy.stabilize(firstPass, rechecks)
        Log.d(tag, "========== URL Test END: ${results.size} results ==========")
        results
    }
}
