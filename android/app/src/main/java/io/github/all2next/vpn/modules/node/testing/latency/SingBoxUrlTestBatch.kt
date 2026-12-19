package io.github.all2next.vpn.modules.node.testing.latency

import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.shared.model.ProxyCore
import android.content.Context
import android.util.Log
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.engine.PortReservation
import io.github.all2next.vpn.core.engine.singbox.SingBoxNativeSession
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator

/** All sing-box nodes in one URL-test batch share one native process. */
internal class SingBoxUrlTestBatch(
    private val context: Context,
    private val nodes: List<Node>,
    private val hysteriaUpMbps: Int,
    private val hysteriaDownMbps: Int
) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val reservations = mutableListOf<PortReservation>()
    private var endpoints = emptyMap<String, LocalSocksEndpoint>()
    private var session: SingBoxNativeSession? = null

    suspend fun start(): SingBoxUrlTestBatch = withContext(Dispatchers.IO) {
        try {
            require(nodes.map(Node::id).toSet().size == nodes.size) {
                "URL Test 节点 ID 必须唯一"
            }
            repeat(nodes.size) { reservations.add(PortReservation()) }
            val orderedEndpoints = reservations.map { LocalSocksEndpoint.unauthenticated(it.port) }
            endpoints = nodes.map(Node::id).zip(orderedEndpoints).toMap()
            val config = SingBoxConfigGenerator().generateUrlTestBatchConfig(
                nodes = nodes,
                endpoints = orderedEndpoints,
                hysteriaUpMbps = hysteriaUpMbps,
                hysteriaDownMbps = hysteriaDownMbps
            )
            CoreBackends.registry.backend(ProxyCore.SING_BOX).validate(context, config)
            reservations.forEach(PortReservation::close)
            reservations.clear()
            session = SingBoxNativeSession(context, orderedEndpoints.first()) { message ->
                Log.w(TAG, message)
            }.start(config)
            waitUntilReady(orderedEndpoints.first())
            this@SingBoxUrlTestBatch
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun port(nodeId: String): Int? = endpoints[nodeId]?.port?.takeUnless { closed.get() }

    suspend fun testNode(
        node: Node,
        targetUrl: String,
        warmupTimeoutMs: Long,
        measurementTimeoutMs: Long
    ): UrlProbeResult = withContext(Dispatchers.IO) {
        val endpoint = endpoints[node.id]
        if (closed.get() || endpoint == null) {
            return@withContext UrlProbeResult(-2, false)
        }
        probeEndpoint(endpoint, targetUrl, warmupTimeoutMs, measurementTimeoutMs)
    }

    private suspend fun waitUntilReady(endpoint: LocalSocksEndpoint) {
        repeat(READY_ATTEMPTS) {
            check(!closed.get()) { "批量 URL Test 核心在启动期间被停止" }
            val ready = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(endpoint.address, endpoint.port), READY_TIMEOUT_MS)
                }
                true
            }.getOrDefault(false)
            if (ready) return
            delay(READY_RETRY_DELAY_MS)
        }
        error("批量 URL Test 核心启动超时")
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        reservations.forEach(PortReservation::close)
        reservations.clear()
        endpoints = emptyMap()
        runCatching { session?.close() }
        session = null
    }

    private companion object {
        const val TAG = "SingBoxUrlTestBatch"
        const val READY_ATTEMPTS = 30
        const val READY_TIMEOUT_MS = 500
        const val READY_RETRY_DELAY_MS = 100L
    }
}
