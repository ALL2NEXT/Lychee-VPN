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

/** 按需启动一个测速批次；同一内核的节点共享进程，每个节点使用独立 SOCKS 入站。 */
internal object UrlTestManager {
    private data class Batch(
        val nodes: Map<String, Node>, val selectedCores: Map<String, ProxyCore>,
        val singBox: SingBoxUrlTestBatch?, val xray: XrayUrlTestBatch?
    )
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
        val selectedCores = nodes.mapNotNull { node ->
            runCatching {
                node.id to NodeTestProxyManager.selectedCore(node)
            }.getOrNull()
        }.toMap()
        val singBoxNodes = nodes.filter {
            selectedCores[it.id] == ProxyCore.SING_BOX
        }
        val singBox = if (singBoxNodes.isEmpty()) null else runCatching {
            SingBoxUrlTestBatch(
                appContext, singBoxNodes, hysteriaUpMbps, hysteriaDownMbps, targetUrl, timeoutMs
            ).start()
        }.onFailure {
            Log.w(TAG, "无法启动共享 sing-box URL Test", it)
        }.getOrNull()
        if (singBox != null) {
            Log.i(TAG, "共享 sing-box URL Test 已启动：nodes=${singBoxNodes.size}")
        }
        val xrayNodes = nodes.filter {
            selectedCores[it.id] == ProxyCore.XRAY
        }
        val xray = if (xrayNodes.isEmpty()) null else runCatching {
            XrayUrlTestBatch(
                appContext, xrayNodes, hysteriaUpMbps, hysteriaDownMbps, targetUrl, timeoutMs
            ).start()
        }.onFailure {
            Log.w(TAG, "无法启动共享 Xray URL Test", it)
        }.getOrNull()
        if (xray != null) {
            Log.i(TAG, "共享 Xray URL Test 已启动：nodes=${xrayNodes.size}")
        }
        batch = Batch(
            nodes.associateBy { it.id }, selectedCores, singBox, xray
        )
    }

    fun sharedPort(nodeId: String): Int? {
        val active = batch ?: return null
        return active.singBox?.port(nodeId) ?: active.xray?.port(nodeId)
    }

    suspend fun testNode(node: Node): UrlProbeResult? = withContext(Dispatchers.IO) {
        val active = batch ?: return@withContext null
        if (node.id !in active.nodes) return@withContext UrlProbeResult(-2)
        when (active.selectedCores[node.id]) {
            ProxyCore.SING_BOX -> active.singBox?.let {
                return@withContext it.testNode(node)
            }
            ProxyCore.XRAY -> active.xray?.let {
                return@withContext it.testNode(node)
            }
            null -> Unit
        }
        UrlProbeResult(-2)
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        val active = mutex.withLock {
            val previous = batch
            batch = null
            previous
        }
        active?.singBox?.close()
        active?.xray?.close()
    }

    private const val TAG = "UrlTestManager"
}
