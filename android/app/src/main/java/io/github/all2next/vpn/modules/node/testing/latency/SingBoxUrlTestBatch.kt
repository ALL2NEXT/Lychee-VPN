package io.github.all2next.vpn.modules.node.testing.latency

import android.content.Context
import android.util.Log
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.CoreBackends
import io.github.all2next.vpn.core.engine.PortReservation
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.engine.singbox.SingBoxNativeSession
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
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
    private var apiPort = 0

    suspend fun start(): SingBoxUrlTestBatch = withContext(Dispatchers.IO) {
        try {
            require(nodes.map(Node::id).toSet().size == nodes.size) {
                "URL Test 节点 ID 必须唯一"
            }
            repeat(nodes.size) { reservations.add(PortReservation()) }
            val apiReservation = PortReservation()
            reservations.add(apiReservation)
            apiPort = apiReservation.port
            val orderedEndpoints = reservations.take(nodes.size)
                .map { LocalSocksEndpoint.unauthenticated(it.port) }
            endpoints = nodes.map(Node::id).zip(orderedEndpoints).toMap()
            val config = SingBoxConfigGenerator().generateUrlTestBatchConfig(
                nodes = nodes,
                endpoints = orderedEndpoints,
                clashApiPort = apiPort,
                hysteriaUpMbps = hysteriaUpMbps,
                hysteriaDownMbps = hysteriaDownMbps
            )
            CoreBackends.registry.backend(ProxyCore.SING_BOX).validate(context, config)
            reservations.forEach(PortReservation::close)
            reservations.clear()
            session = SingBoxNativeSession(context, orderedEndpoints.first()) { message ->
                Log.w(TAG, message)
            }.start(config)
            waitUntilReady()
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
        val timeout = timeoutMs.coerceAtLeast(1L)
        val requestUrl = "http://127.0.0.1:$apiPort/proxies/${encode(node.id)}/delay" +
            "?url=${encode(targetUrl)}&timeout=${timeout.coerceAtMost(MAX_API_TIMEOUT_MS)}"
        val delayMs = runCatching {
            val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = MIN_CONNECT_TIMEOUT_MS
                readTimeout = (timeout + RESPONSE_TIMEOUT_MARGIN_MS)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                requestMethod = "GET"
            }
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    return@runCatching -2
                }
                JsonParser.parseString(
                    connection.inputStream.bufferedReader().use { it.readText() }
                ).asJsonObject.get("delay")?.asInt?.takeIf { it > 0 } ?: -2
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(-2)
        UrlProbeResult(delayMs)
    }

    private suspend fun waitUntilReady() {
        repeat(READY_ATTEMPTS) {
            check(!closed.get()) { "批量 URL Test 核心在启动期间被停止" }
            val ready = runCatching {
                val connection = (URL("http://127.0.0.1:$apiPort/version").openConnection()
                    as HttpURLConnection).apply {
                    connectTimeout = READY_TIMEOUT_MS
                    readTimeout = READY_TIMEOUT_MS
                    requestMethod = "GET"
                }
                try {
                    connection.responseCode == HttpURLConnection.HTTP_OK
                } finally {
                    connection.disconnect()
                }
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
        apiPort = 0
        runCatching { session?.close() }
        session = null
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private companion object {
        const val TAG = "SingBoxUrlTestBatch"
        const val READY_ATTEMPTS = 30
        const val READY_TIMEOUT_MS = 500
        const val READY_RETRY_DELAY_MS = 100L
        const val MIN_CONNECT_TIMEOUT_MS = 1_000
        const val RESPONSE_TIMEOUT_MARGIN_MS = 1_000L
        const val MAX_API_TIMEOUT_MS = 32_767L
    }
}
