package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress

/** 按用户排列的查询规则补充节点地区代码。 */
object NodeLocationResolver {
    private const val MAX_CONCURRENCY = 8
    internal val remote = IpWhoLookup()

    suspend fun enrichNodes(
        nodes: List<Node>,
        methods: List<RegionLookupMethod>,
        geoIpDatabase: File
    ): List<Node> {
        return nodes.chunked(MAX_CONCURRENCY).flatMap { batch ->
            coroutineScope {
                batch.map { node ->
                    async(Dispatchers.IO) { enrichNode(node, methods, geoIpDatabase) }
                }.awaitAll()
            }
        }
    }

    private suspend fun enrichNode(
        node: Node,
        methods: List<RegionLookupMethod>,
        geoIpDatabase: File
    ): Node {
        val resolvedCountry = resolveCountryByRules(node, methods, geoIpDatabase)
        if (resolvedCountry == null) return node

        val resolvedName = CountryCodeResolver.displayName(resolvedCountry)
        return node.copy(
            country = resolvedCountry,
            countryName = resolvedName ?: node.countryName
        )
    }

    private suspend fun resolveCountryByRules(
        node: Node,
        methods: List<RegionLookupMethod>,
        geoIpDatabase: File
    ): String? {
        var addresses: List<InetAddress>? = null
        // 按卡片顺序尝试查询，首个识别到地区的方式决定最终结果。
        for (method in methods) {
            val country = when (method) {
                RegionLookupMethod.NODE_NAME ->
                    CountryCodeResolver.fromNodeName(node.name)
                        ?: CountryCodeResolver.fromFlagEmoji(node.name)
                        ?: CountryCodeResolver.fromNodeName(node.countryName)
                        ?: CountryCodeResolver.fromFlagEmoji(node.countryName)

                RegionLookupMethod.LOCAL_GEOIP -> {
                    if (addresses == null) addresses = resolvePublicAddresses(node.server)
                    addresses.orEmpty().firstNotNullOfOrNull {
                        XrayGeoIpDatabase.lookup(geoIpDatabase, it)
                    }
                }

                RegionLookupMethod.REMOTE_API -> {
                    if (addresses == null) addresses = resolvePublicAddresses(node.server)
                    val address = addresses.orEmpty().firstOrNull()
                    if (address == null) null else remote.get(address)?.country
                }
            }
            if (country != null) return country
        }
        return null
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
