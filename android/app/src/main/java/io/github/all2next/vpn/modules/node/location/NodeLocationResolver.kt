package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class LocationDnsCache(private val now: () -> Long) {
    private data class Entry(val ips: List<InetAddress>, val time: Long)
    private val entries = object : LinkedHashMap<String, Entry>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > 4096
    }

    suspend fun resolve(host: String, query: suspend (String) -> List<InetAddress>): List<InetAddress> {
        synchronized(entries) {
            entries[host]?.let { if (now() - it.time < 300_000L) return it.ips }
        }
        val ips = withTimeoutOrNull(3_000L) { query(host) }.orEmpty()
        currentCoroutineContext().ensureActive()
        if (ips.isNotEmpty()) synchronized(entries) { entries[host] = Entry(ips, now()) }
        return ips
    }
}

internal object NodeLocationResolver {
    private const val MAX_CONCURRENCY = 32
    private val dns = LocationDnsCache { android.os.SystemClock.elapsedRealtime() }

    suspend fun classify(
        nodes: List<Node>,
        method: RegionLookupMethod,
        resolve: suspend (String) -> List<InetAddress>,
        lookup: (InetAddress) -> String?,
        cache: LocationDnsCache = dns,
        write: suspend (List<Node>) -> Unit
    ) {
        if (method == RegionLookupMethod.NODE_NAME) {
            nodes.chunked(256).forEach { batch ->
                write(batch.map(::classifyByName))
            }
            return
        }
        classifyByEntryGeoIp(nodes, resolve, lookup, cache, write)
    }

    private fun classifyByName(node: Node): Node {
        val code = CountryCodeResolver.fromNodeName(node.name)
            ?: CountryCodeResolver.fromFlagEmoji(node.name)
            ?: Node.UNKNOWN_COUNTRY
        val name = CountryCodeResolver.displayName(code) ?: "未知地区"
        return node.copy(country = code, countryName = name)
    }

    private suspend fun classifyByEntryGeoIp(
        nodes: List<Node>,
        resolve: suspend (String) -> List<InetAddress>,
        lookup: (InetAddress) -> String?,
        cache: LocationDnsCache,
        write: suspend (List<Node>) -> Unit
    ) = coroutineScope {
        val groups = nodes.groupBy { it.server.trim().removeSurrounding("[", "]").lowercase() }
        val pending = ConcurrentLinkedQueue(groups.entries)
        val completed = ConcurrentLinkedQueue<List<Node>>()
        val workers = launch {
            repeat(minOf(MAX_CONCURRENCY, groups.size)) {
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val (host, group) = pending.poll() ?: break
                        val ips = try {
                            if (host.isBlank()) emptyList() else cache.resolve(host, resolve)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // 系统解析器异常或响应损坏只影响当前域名。
                            currentCoroutineContext().ensureActive()
                            emptyList()
                        }
                        val code = ips.firstNotNullOfOrNull(lookup) ?: Node.UNKNOWN_COUNTRY
                        val name = CountryCodeResolver.displayName(code) ?: "未知地区"
                        completed.add(group.map { it.copy(country = code, countryName = name) })
                    }
                }
            }
        }
        do {
            val finished = withTimeoutOrNull(200L) { workers.join() } != null
            val batch = buildList { while (true) addAll(completed.poll() ?: break) }
            currentCoroutineContext().ensureActive()
            if (batch.isNotEmpty()) write(batch)
        } while (!finished)
    }
}
