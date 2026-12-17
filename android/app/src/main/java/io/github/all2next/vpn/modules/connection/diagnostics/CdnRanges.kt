package io.github.all2next.vpn.modules.connection.diagnostics

import com.google.gson.JsonParser
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import java.net.InetAddress

/** 原始、入口和出口共用本地 CDN 网段，优先匹配最长前缀。 */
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

    fun result(source: String, address: String, bytes: ByteArray, enabled: Boolean = true): IpAddressProbeResult {
        val activeRanges = if (enabled) ranges else null
        return IpAddressProbeResult(
            source = source,
            address = address,
            normalizedAddress = InetAddress.getByAddress(bytes).hostAddress,
            cdnProvider = activeRanges?.firstOrNull { it.matches(bytes) }?.provider,
            cdnRangesAvailable = activeRanges != null
        )
    }
}
