package io.github.all2next.vpn.core.engine

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.PolicyRuntime
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.delay

/** The controller is owned by one runner. All calls run on the IO dispatcher. */
internal class ClashEndpoint(val port: Int, val secret: String) {
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun request(path: String, body: JsonObject? = null, timeout: Int = 3000): JsonObject? {
        val connection = URL("http://127.0.0.1:$port/$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 1000
            connection.readTimeout = timeout
            if (secret.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $secret")
            if (body != null) {
                connection.requestMethod = "PUT"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            if (status == 204 || ("/delay?" in path && status in listOf(503, 504))) return null
            check(status == 200) { "Clash API HTTP $status" }
            return connection.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        } finally {
            connection.disconnect()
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
