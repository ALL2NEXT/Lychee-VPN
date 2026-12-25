package io.github.all2next.vpn.modules.node.testing.latency

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import android.util.Log
import kotlinx.coroutines.*
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.util.parallelMapOrdered
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * 节点延迟测试器
 * 支持 TCPing (Socket) 和内核内置 URL Test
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
                    LatencyResult(node.id, finalLatency, true, connectionRefused = true)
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
        timeoutMs: Long = io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_TEST_TIMEOUT,
        concurrency: Int = io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_CONCURRENCY,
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
                val result = testNodeSimple(node, TestLimits.tcpingTimeout.snap(timeoutMs))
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

    /** 通过内核内置 URL 测试执行单次探测，并发由调用方控制。 */
    suspend fun urlTestAllNodes(
        nodes: List<Node>,
        concurrency: Int = io.github.all2next.vpn.core.platform.configuration.AppConfig.URL_TEST_CONCURRENCY,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null,
        onNodeTestingChanged: ((nodeId: String, testing: Boolean) -> Unit)? = null,
        onNodeResult: (suspend (LatencyResult) -> Unit)? = null
    ): List<LatencyResult> = withContext(Dispatchers.IO) {
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)
        val lastProgressAt = java.util.concurrent.atomic.AtomicLong(0L)

        parallelMapOrdered(nodes, concurrency) { node ->
            onNodeTestingChanged?.invoke(node.id, true)
            try {
                val probe = checkNotNull(UrlTestManager.testNode(node)) {
                    "Native URL Test batch has not started"
                }
                val result = LatencyResult(node.id, probe.delayMs, probe.delayMs > 0)
                onNodeResult?.invoke(result)
                reportProgress(completedCount.incrementAndGet(), nodes.size, lastProgressAt, onProgress)
                result
            } finally {
                onNodeTestingChanged?.invoke(node.id, false)
            }
        }
    }
}
