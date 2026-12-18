package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress

/** 先查询本地 GeoIP，未命中时再远程查询节点地区。 */
object NodeLocationResolver {
    private const val MAX_CONCURRENCY = 8
    internal val remote = IpWhoLookup()

    suspend fun enrichNodes(
        nodes: List<Node>,
        geoIpDatabase: File
    ): List<Node> {
        return nodes.chunked(MAX_CONCURRENCY).flatMap { batch ->
            coroutineScope {
                batch.map { node ->
                    async(Dispatchers.IO) { enrichNode(node, geoIpDatabase) }
                }.awaitAll()
            }
        }
    }

    private suspend fun enrichNode(
        node: Node,
        geoIpDatabase: File
    ): Node {
        val resolvedCountry = resolveCountryByRules(node, geoIpDatabase)
        if (resolvedCountry == null) return node

        val resolvedName = CountryCodeResolver.displayName(resolvedCountry)
        return node.copy(
            country = resolvedCountry,
            countryName = resolvedName ?: node.countryName
        )
    }

    private suspend fun resolveCountryByRules(
        node: Node,
        geoIpDatabase: File
    ): String? {
        val addresses = resolvePublicAddresses(node.server)
        val local = addresses.firstNotNullOfOrNull { XrayGeoIpDatabase.lookup(geoIpDatabase, it) }
        if (local != null) return local
        val address = addresses.firstOrNull() ?: return null
        return remote.get(address)?.country
    }

    private suspend fun resolvePublicAddresses(server: String): List<InetAddress> =
        withContext(Dispatchers.IO) {
            val host = server.trim().removePrefix("[").removeSuffix("]")
            if (host.isBlank()) return@withContext emptyList()

            runCatching {
                InetAddress.getAllByName(host)
                    .asSequence()
                    .filter(::isPublicAddress)
                    .distinctBy { it.hostAddress?.substringBefore('%') }
                    .toList()
            }.getOrDefault(emptyList())
        }
}
