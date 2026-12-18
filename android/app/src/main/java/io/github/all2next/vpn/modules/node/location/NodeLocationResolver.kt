package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible

internal object NodeLocationResolver {
    private const val MAX_CONCURRENCY = 8

    suspend fun enrichNodes(nodes: List<Node>, geoIpDatabase: File): List<Node> =
        classify(nodes, InetAddress::getAllByName) { XrayGeoIpDatabase.lookup(geoIpDatabase, it) }

    internal suspend fun classify(
        nodes: List<Node>,
        resolve: (String) -> Array<InetAddress>,
        lookup: (InetAddress) -> String?
    ): List<Node> = coroutineScope {
        fun host(node: Node) = node.server.trim().removeSurrounding("[", "]").lowercase()
        val countries = mutableMapOf<String, String>()
        // 同批次域名共享解析结果，不同域名解析到相同 IP 时也只查一次，包括未命中。
        val addresses = ConcurrentHashMap<InetAddress, String>()
        nodes.map(::host).distinct().chunked(MAX_CONCURRENCY).forEach { batch ->
            batch.map { server ->
                async(Dispatchers.IO) {
                    val ips = try {
                        if (server.isBlank()) emptyArray() else runInterruptible { resolve(server) }
                    } catch (_: UnknownHostException) {
                        emptyArray()
                    } catch (_: SecurityException) {
                        emptyArray()
                    }
                    val country = ips.firstNotNullOfOrNull { ip ->
                        addresses.computeIfAbsent(ip) { lookup(it) ?: Node.UNKNOWN_COUNTRY }
                            .takeUnless { it == Node.UNKNOWN_COUNTRY }
                    }
                    server to (country ?: Node.UNKNOWN_COUNTRY)
                }
            }.awaitAll().toMap(countries)
        }
        nodes.map { node ->
            val code = countries.getValue(host(node))
            node.copy(country = code, countryName = CountryCodeResolver.displayName(code) ?: "未知地区")
        }
    }
}
