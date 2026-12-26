package io.github.all2next.vpn.modules.node.testing.latency

import android.content.Context
import android.util.Log
import io.github.all2next.vpn.core.engine.ClashEndpoint
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.core.engine.PortReservation
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.engine.singbox.SingBoxNativeSession
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.Node
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** 一个 URL Test 批次内的全部 sing-box 节点共享一个原生进程，由内核 Clash API 执行单次延迟测试。 */
internal class SingBoxUrlTestBatch(
    private val context: Context,
    private val nodes: List<Node>,
    private val hysteriaUpMbps: Int,
    private val hysteriaDownMbps: Int,
    private val targetUrl: String,
    private val timeoutMs: Long
) : AutoCloseable {
    private val closed = AtomicBoolean()
    private val reservations = mutableListOf<PortReservation>()
    private var endpoints = emptyMap<String, LocalSocksEndpoint>()
    private var session: SingBoxNativeSession? = null
    private var api: ClashEndpoint? = null

    suspend fun start(): SingBoxUrlTestBatch = withContext(Dispatchers.IO) {
        try {
            require(nodes.map(Node::id).toSet().size == nodes.size) {
                "URL Test 节点 ID 必须唯一"
            }
            repeat(nodes.size) { reservations.add(PortReservation()) }
            val apiReservation = PortReservation()
            reservations.add(apiReservation)
            val controller = ClashEndpoint(apiReservation.port, java.util.UUID.randomUUID().toString())
            api = controller
            val orderedEndpoints = reservations.take(nodes.size)
                .map { LocalSocksEndpoint.unauthenticated(it.port) }
            endpoints = nodes.map(Node::id).zip(orderedEndpoints).toMap()
            val config = SingBoxConfigGenerator().generateUrlTestBatchConfig(
                nodes = nodes,
                endpoints = orderedEndpoints,
                clashApiPort = controller.port,
                secret = controller.secret,
                hysteriaUpMbps = hysteriaUpMbps,
                hysteriaDownMbps = hysteriaDownMbps
            )
            CoreBackends.registry.backend().validate(context, config)
            reservations.forEach(PortReservation::close)
            reservations.clear()
            session = SingBoxNativeSession(context, orderedEndpoints.first()) { message ->
                Log.w(TAG, message)
            }.start(config)
            controller.awaitReady()
            this@SingBoxUrlTestBatch
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun port(nodeId: String): Int? = endpoints[nodeId]?.port?.takeUnless { closed.get() }

    /** 调用内核 Clash API 的延迟测试接口，由内核完成一次 204 请求。 */
    suspend fun testNode(node: Node): UrlProbeResult = withContext(Dispatchers.IO) {
        if (closed.get() || node.id !in endpoints) return@withContext UrlProbeResult(-2)
        UrlProbeResult(runCatching { api?.measure(node.id, targetUrl, timeoutMs) }.getOrNull() ?: -2)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        reservations.forEach(PortReservation::close)
        reservations.clear()
        endpoints = emptyMap()
        api = null
        runCatching { session?.close() }
        session = null
    }

    private companion object {
        const val TAG = "SingBoxUrlTestBatch"
    }
}
