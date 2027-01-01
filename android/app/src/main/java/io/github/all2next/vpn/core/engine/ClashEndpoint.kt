package io.github.all2next.vpn.core.engine

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.PROXY_SELECTOR_TAG
import io.github.all2next.vpn.shared.model.RoutingModes
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** The controller is owned by one runner. All calls run on the IO dispatcher. */
internal class ClashEndpoint(val port: Int, val secret: String) {
    private fun encode(value: String) =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(1, TimeUnit.SECONDS)
        .build()

    private fun request(
        path: String,
        body: JsonObject? = null,
        timeout: Int = 3000,
        method: String = if (body == null) "GET" else "PUT"
    ): JsonObject? {
        val request = Request.Builder().url("http://127.0.0.1:$port/$path")
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
        if (secret.isNotEmpty()) request.header("Authorization", "Bearer $secret")
        val call = client.newCall(request.build())
        call.timeout().timeout(timeout.toLong(), TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            val status = response.code
            if (status == 204 || ("/delay?" in path && status in listOf(503, 504))) return null
            check(status == 200) { "Clash API HTTP $status" }
            return JsonParser.parseReader(checkNotNull(response.body).charStream()).asJsonObject
        }
    }

    fun modes(withLan: Boolean): RoutingModes {
        val name = checkNotNull(request("configs"))["mode"].asString
        return RoutingModes.combinations(withLan)
            .single { it.name.equals(name, ignoreCase = true) }
    }

    fun changeModes(target: RoutingModes): RoutingModes {
        request(
            "configs",
            JsonObject().apply { addProperty("mode", target.name) },
            method = "PATCH"
        )
        // SetMode silently ignores unknown values and still returns HTTP 204.
        return modes(target.lan != null).also {
            check(it == target) { "内核未应用路由模式" }
        }
    }

    suspend fun awaitReady() {
        repeat(30) {
            if (runCatching { request("version", timeout = 500) }.isSuccess) return
            delay(100)
        }
        error("Clash API 启动超时")
    }

    fun measure(tag: String, url: String, timeout: Long): Int? {
        val ms = timeout.coerceIn(1, 32767)
        return request(
            "proxies/${encode(tag)}/delay?url=${encode(url)}&timeout=$ms",
            timeout = ms.toInt() + 1000
        )?.get("delay")?.asInt?.takeIf { it > 0 }
    }

    fun activeExits(pool: ConnectionPool): Set<String> {
        val connections = request("connections")?.get("connections")
            ?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptySet()
        return connections.mapNotNullTo(linkedSetOf()) { entry ->
            entry.asJsonObject.getAsJsonArray("chains")?.firstOrNull()?.asString
                ?.takeIf { it in pool.nodes }
        }
    }

    fun read(pool: ConnectionPool): ConnectionRuntime {
        val entries = checkNotNull(request("proxies")).getAsJsonObject("proxies")
        val selector = checkNotNull(entries.getAsJsonObject(PROXY_SELECTOR_TAG))
            .get("now").asString
        check(selector == AUTO_OUTBOUND_TAG || selector in pool.nodes)
        val automaticExit = if (selector == AUTO_OUTBOUND_TAG) {
            checkNotNull(entries.getAsJsonObject(AUTO_OUTBOUND_TAG))
                .get("now")?.asString
                ?.takeIf { it in pool.nodes }
        } else {
            null
        }
        val delays = linkedMapOf<String, Int>()
        for (tag in pool.nodes.keys) {
            val history = checkNotNull(entries.getAsJsonObject(tag))
                .getAsJsonArray("history")
            history.lastOrNull()?.asJsonObject?.get("delay")?.asInt
                ?.takeIf { it > 0 }
                ?.let { delays[tag] = it }
        }
        return ConnectionRuntime(
            pool = pool,
            selectorTarget = selector,
            automaticExit = automaticExit,
            delays = delays
        )
    }

    fun select(pool: ConnectionPool, target: String): ConnectionRuntime {
        require(target == AUTO_OUTBOUND_TAG || target in pool.nodes) {
            "目标出站未加载"
        }
        val before = read(pool)
        if (before.selectorTarget == target) return before
        fun put(value: String) {
            request(
                "proxies/${encode(PROXY_SELECTOR_TAG)}",
                JsonObject().apply { addProperty("name", value) }
            )
        }
        try {
            put(target)
            return read(pool).also { after ->
                check(after.selectorTarget == target) { "代理选择未生效" }
            }
        } catch (error: Exception) {
            runCatching { put(before.selectorTarget) }
            throw error
        }
    }
}
