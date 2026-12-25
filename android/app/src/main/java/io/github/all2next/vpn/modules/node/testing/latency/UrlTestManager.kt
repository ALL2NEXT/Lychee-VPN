package io.github.all2next.vpn.modules.node.testing.latency

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.node.testing.common.NodeTestProxyManager
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyCore

/** 按需启动一个测速批次；同批次的 sing-box 节点共享进程，每个节点使用独立 SOCKS 入站。 */
internal object UrlTestManager {
    private data class Batch(val nodes: Set<String>, val singBox: SingBoxUrlTestBatch?)

    private val mutex = Mutex()
    @Volatile private var batch: Batch? = null

    suspend fun start(
        context: Context,
        nodes: List<Node>,
        targetUrl: String,
        timeoutMs: Long,
        hysteriaUpMbps: Int = AppConfig.HYSTERIA_UP_MBPS,
        hysteriaDownMbps: Int = AppConfig.HYSTERIA_DOWN_MBPS,
    ) = mutex.withLock {
        check(batch == null) { "A native probe batch is already running" }
        val appContext = context.applicationContext
        val testableNodes = nodes.filter { node ->
            runCatching { NodeTestProxyManager.selectedCore(node) == ProxyCore.SING_BOX }.getOrDefault(false)
        }
        val singBox = if (testableNodes.isEmpty()) null else runCatching {
            SingBoxUrlTestBatch(
                appContext, testableNodes, hysteriaUpMbps, hysteriaDownMbps, targetUrl, timeoutMs
            ).start()
        }.onFailure {
            Log.w(TAG, "无法启动共享 sing-box URL Test", it)
        }.getOrNull()
        if (singBox != null) {
            Log.i(TAG, "共享 sing-box URL Test 已启动：nodes=${testableNodes.size}")
        }
        batch = Batch(testableNodes.mapTo(mutableSetOf(), Node::id), singBox)
    }

    fun sharedPort(nodeId: String): Int? = batch?.singBox?.port(nodeId)

    suspend fun testNode(node: Node): UrlProbeResult? = withContext(Dispatchers.IO) {
        val active = batch ?: return@withContext null
        if (node.id !in active.nodes) return@withContext UrlProbeResult(-2)
        active.singBox?.testNode(node) ?: UrlProbeResult(-2)
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        val active = mutex.withLock {
            val previous = batch
            batch = null
            previous
        }
        active?.singBox?.close()
    }

    private const val TAG = "UrlTestManager"
}
