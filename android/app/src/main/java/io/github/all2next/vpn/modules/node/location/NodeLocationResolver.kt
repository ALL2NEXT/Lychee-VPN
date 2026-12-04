package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 按用户排列的查询规则补充节点地区代码。 */
object NodeLocationResolver {
    private const val GEO_LOOKUP_HOST = "ipwho.is"
    private const val MAX_CONCURRENCY = 8

    private val client = NetworkClient.withUserAgent(OkHttpClient.Builder())
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    private val remoteCountryCache = ConcurrentHashMap<String, String>()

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

    /** 仅根据已检测到的公网 IP 查询地区，不读取节点名称或节点地区信息。 */
    suspend fun resolveIpCountry(
        ipAddress: String,
        methods: List<RegionLookupMethod>,
        geoIpDatabase: File
    ): String? = withContext(Dispatchers.IO) {
        val address = parseNumericAddress(ipAddress) ?: return@withContext null
        for (method in methods) {
            val country = when (method) {
                RegionLookupMethod.NODE_NAME -> null
                RegionLookupMethod.LOCAL_GEOIP -> XrayGeoIpDatabase.lookup(geoIpDatabase, address)
                RegionLookupMethod.REMOTE_API -> resolveRemoteCountry(address)
            }
            if (country != null) return@withContext country
        }
        null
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
                    if (address == null) null else resolveRemoteCountry(address)
                }
            }
            if (country != null) return country
        }
        return null
    }

    private suspend fun resolveRemoteCountry(address: InetAddress): String? {
        val ip = address.hostAddress?.substringBefore('%') ?: return null
        remoteCountryCache[ip]?.let { return it }

        return runCatching {
            val url = HttpUrl.Builder()
                .scheme("https")
                .host(GEO_LOOKUP_HOST)
                .addPathSegment(ip)
                .build()
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val json = JsonParser.parseString(response.body?.string().orEmpty()).asJsonObject
                if (json.get("success")?.asBoolean != true) return@runCatching null
                CountryCodeResolver.normalizeCountryCode(
                    json.get("country_code")?.asString
                )
            }
        }.getOrNull()?.also { remoteCountryCache[ip] = it }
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

    private fun parseNumericAddress(value: String): InetAddress? {
        val address = value.trim().removePrefix("[").removeSuffix("]")
        if (address.isBlank() || '%' in address) return null
        val looksLikeIpv4 = address.count { it == '.' } == 3 && ':' !in address
        val looksLikeIpv6 = ':' in address && address.matches(Regex("[0-9a-fA-F:.]+"))
        if (!looksLikeIpv4 && !looksLikeIpv6) return null
        if (looksLikeIpv4 && address.split('.').any { part ->
                part.isEmpty() || part.length > 3 || part.toIntOrNull()?.let { it in 0..255 } != true
            }
        ) return null
        return runCatching { InetAddress.getByName(address) }.getOrNull()
    }

    private fun isPublicAddress(address: InetAddress): Boolean {
        if (
            address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return false
        }

        if (address is Inet6Address) {
            val firstByte = address.address.firstOrNull()?.toInt()?.and(0xFF) ?: return false
            if ((firstByte and 0xFE) == 0xFC) return false
        }
        return true
    }
}
