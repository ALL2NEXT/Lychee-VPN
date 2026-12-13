package io.github.all2next.vpn.modules.connection.diagnostics

import com.google.gson.JsonParser
import java.net.InetAddress

/** 仅匹配探针返回的出口地址，不解析线路域名，也不判断中转类型。 */
internal object CloudflareRanges {
    private data class Range(val network: ByteArray, val prefix: Int) {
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
                    .getAsJsonArray("Cloudflare").map { entry ->
                        val (host, length) = entry.asString.split('/')
                        val bytes = InetAddress.getByName(host).address
                        val prefix = length.toInt()
                        require(prefix in 1..bytes.size * 8)
                        Range(bytes, prefix)
                    }.ifEmpty { null }
            }
        }.getOrNull()
    }

    fun contains(address: ByteArray): Boolean? = ranges?.any { it.matches(address) }
}
