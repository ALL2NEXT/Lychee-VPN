package io.github.all2next.vpn.modules.node.testing.latency

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.core.engine.CoreRequest
import io.github.all2next.vpn.core.engine.PortReservation
import io.github.all2next.vpn.core.engine.xray.XrayNativeSession
import io.github.all2next.vpn.core.engine.xray.XrayVpnConfig
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyCore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** 一个 URL Test 批次内的全部 Xray 节点共享一个原生进程，由内核 Observatory 执行一次 URL 探测。 */
internal class XrayUrlTestBatch(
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
    private var session: XrayNativeSession? = null
    private val resultsLock = Any()
    private val results = mutableMapOf<String, Int>()
    private val waiters = mutableMapOf<String, CompletableDeferred<Int>>()

    suspend fun start(): XrayUrlTestBatch = withContext(Dispatchers.IO) {
        try {
            require(nodes.map(Node::id).toSet().size == nodes.size) {
                "URL Test 节点 ID 必须唯一"
            }
            repeat(nodes.size) { reservations.add(PortReservation()) }
            val orderedEndpoints = reservations.map { LocalSocksEndpoint.unauthenticated(it.port) }
            endpoints = nodes.map(Node::id).zip(orderedEndpoints).toMap()
            val requests = nodes.zip(orderedEndpoints) { node, endpoint ->
                CoreRequest(
                    node = node,
                    endpoint = endpoint,
                    hysteriaUpMbps = hysteriaUpMbps,
                    hysteriaDownMbps = hysteriaDownMbps
                )
            }
            val config = XrayVpnConfig.generateUrlTestBatch(requests, targetUrl)
            CoreBackends.registry.backend(ProxyCore.XRAY).validate(context, config)
            reservations.forEach(PortReservation::close)
            reservations.clear()
            session = XrayNativeSession(context, orderedEndpoints.first(), { message ->
                Log.w(TAG, message)
            }) { event ->
                handleEvent(event)
            }.start(config)
            this@XrayUrlTestBatch
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun port(nodeId: String): Int? = endpoints[nodeId]?.port?.takeUnless { closed.get() }

    suspend fun testNode(node: Node): UrlProbeResult = withContext(Dispatchers.IO) {
        if (closed.get() || node.id !in endpoints) return@withContext UrlProbeResult(-2)
        val waiter = synchronized(resultsLock) {
            results[node.id]?.let { CompletableDeferred(it) }
                ?: CompletableDeferred<Int>().also { waiters[node.id] = it }
        }
        val delayMs = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L) + EVENT_GRACE_MS) {
            waiter.await()
        } ?: -2
        UrlProbeResult(delayMs)
    }

    private fun handleEvent(event: JsonObject) {
        if (event.get("event")?.asString != "urltest-results") return
        val byTag = nodes.mapIndexed { index, node -> "urltest-out-$index" to node.id }.toMap()
        val measured = event.getAsJsonArray("status")?.mapNotNull { item ->
            val status = item.asJsonObject
            val id = byTag[status.get("outbound_tag")?.asString] ?: return@mapNotNull null
            id to if (status.get("alive")?.asBoolean == true) {
                (status.get("delay")?.asInt ?: 0).coerceAtLeast(1)
            } else -2
        } ?: return
        synchronized(resultsLock) {
            measured.forEach { (id, delay) ->
                if (id in results) return@forEach
                results[id] = delay
                waiters.remove(id)?.complete(delay)
            }
        }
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
        const val TAG = "XrayUrlTestBatch"
        const val EVENT_GRACE_MS = 500L
    }
}
