package io.github.all2next.vpn.core.engine

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.PolicyRuntime
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import io.github.all2next.vpn.shared.model.RoutingModes
import java.net.Proxy
import java.net.URLEncoder
import kotlinx.coroutines.delay

/** The controller is owned by one runner. All calls run on the IO dispatcher. */
internal class ClashEndpoint(val port: Int, val secret: String) {
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(1, TimeUnit.SECONDS)
        .build()

    private fun request(
        path: String, body: JsonObject? = null, timeout: Int = 3000,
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
        return RoutingModes.combinations(withLan).single { it.name.equals(name, ignoreCase = true) }
    }

    fun changeModes(target: RoutingModes): RoutingModes {
        request("configs", JsonObject().apply { addProperty("mode", target.name) }, method = "PATCH")
        // SetMode silently ignores unknown values and still returns HTTP 204.
        return modes(target.lan != null).also { check(it == target) { "内核未应用路由模式" } }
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
        return request("proxies/${encode(tag)}/delay?url=${encode(url)}&timeout=$ms",
            timeout = ms.toInt() + 1000)?.get("delay")?.asInt?.takeIf { it > 0 }
    }

    /** The pinned core lists the resolved leaf first, followed by its group chain. */
    fun activeExits(pool: PolicyPool): Set<String> {
        val connections = request("connections")?.get("connections")?.takeIf { it.isJsonArray }
            ?.asJsonArray ?: return emptySet()
        return connections.mapNotNullTo(linkedSetOf()) { entry ->
            entry.asJsonObject.getAsJsonArray("chains")?.firstOrNull()?.asString?.takeIf { it in pool.nodes }
        }
    }

    fun read(pool: PolicyPool): PolicyRuntime {
        val entries = checkNotNull(request("proxies")).getAsJsonObject("proxies")
        val selectors = mutableMapOf<String, String>()
        val automatic = mutableMapOf<String, String>()
        val delays = mutableMapOf<String, Int>()
        for ((tag, group) in pool.groups) {
            val proxy = checkNotNull(entries.getAsJsonObject(tag))
            val now = proxy.get("now").asString
            if (group.automatic && now.isEmpty()) continue
            check(now in group.members)
            if (group.automatic) automatic[tag] = now else selectors[tag] = now
        }
        for (tag in pool.nodes.keys) {
            val history = checkNotNull(entries.getAsJsonObject(tag)).getAsJsonArray("history")
            history.lastOrNull()?.asJsonObject?.get("delay")?.asInt?.takeIf { it > 0 }?.let { delays[tag] = it }
        }
        return PolicyRuntime(pool, selectors, automatic, delays)
    }

    fun select(pool: PolicyPool, path: Map<String, String>): PolicyRuntime {
        val before = read(pool)
        val changed = path.filter { (tag, value) -> before.selectors[tag] != value }
        if (changed.isEmpty()) return before
        changed.forEach { (tag, value) ->
            val group = pool.groups.getValue(tag)
            require(!group.automatic && value in group.members)
        }
        fun put(tag: String, value: String) {
            request("proxies/${encode(tag)}", JsonObject().apply { addProperty("name", value) })
        }
        try {
            changed.forEach(::put)
            return read(pool).also { after ->
                check(path.all { (tag, value) -> after.selectors[tag] == value })
            }
        } catch (error: Exception) {
            changed.keys.reversed().forEach { tag -> runCatching { put(tag, before.selectors.getValue(tag)) } }
            throw error
        }
    }
}
