package io.github.all2next.vpn.modules.connection.diagnostics

import com.google.gson.JsonParser
import java.net.InetAddress

/** 按最长前缀匹配本地 CDN 网段。出口检测仅查询 Cloudflare。 */
internal object CdnRanges {
    private data class Range(val provider: String, val network: ByteArray, val prefix: Int) {
        fun matches(ip: ByteArray): Boolean {
            if (network.size != ip.size) return false
            val whole = prefix / 8
            for (index in 0 until whole) {
                if (network[index] != ip[index]) return false
            }
            val bits = prefix % 8
            if (bits == 0) return true
            val mask = 0xff shl (8 - bits)
            return ((network[whole].toInt() xor ip[whole].toInt()) and mask) == 0
        }
    }

    private val ranges by lazy {
        runCatching {
            val stream = checkNotNull(javaClass.getResourceAsStream("/cdn-ip-ranges.json"))
            stream.bufferedReader().use { reader ->
                JsonParser.parseReader(reader).asJsonObject.getAsJsonObject("providers")
                    .entrySet().flatMap { (provider, ranges) ->
                        ranges.asJsonArray.map { entry ->
                            val (host, length) = entry.asString.split('/')
                            val bytes = InetAddress.getByName(host).address
                            val prefix = length.toInt()
                            require(prefix in 1..bytes.size * 8)
                            Range(provider, bytes, prefix)
                        }
                    }.sortedByDescending { it.prefix }.ifEmpty { null }
            }
        }.getOrNull()
    }

    private val cloudflare by lazy { ranges?.filter { it.provider == "Cloudflare" }?.ifEmpty { null } }

    fun isCloudflare(address: ByteArray): Boolean? = cloudflare?.any { it.matches(address) }

    fun provider(address: ByteArray): String? = ranges?.firstOrNull { it.matches(address) }?.provider

    val available: Boolean get() = ranges != null
}
