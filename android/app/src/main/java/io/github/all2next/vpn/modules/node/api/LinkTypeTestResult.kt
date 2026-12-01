package io.github.all2next.vpn.modules.node.api

import java.net.InetAddress

internal enum class LinkTypeTestState(val title: String) {
    IDLE("未检测"),
    TESTING("检测中"),
    DIRECT("直连"),
    RELAY("普通中转"),
    CDN_RELAY("CDN 中转"),
    NOT_CONNECTED("未连接"),
    ERROR("检测失败")
}

internal data class LinkTypeTestResult(
    val state: LinkTypeTestState = LinkTypeTestState.IDLE,
    val serverAddress: String = "",
    val entryIps: List<String> = emptyList(),
    val exitIp: String = "",
    /** Only entry IPs are looked up; the IP-check service's CDN is irrelevant. */
    val entryCdnProviders: Map<String, String> = emptyMap(),
    val message: String = ""
)

/** Parses literals without ever resolving a hostname supplied by an HTTP response. */
internal object LinkIpAddress {
    fun parse(value: String): InetAddress? {
        val host = value.trim().removePrefix("[").removeSuffix("]")
        if (host.isEmpty() || '%' in host) return null
        if (':' in host) {
            if (!host.all { it in "0123456789abcdefABCDEF:." }) return null
            return runCatching { InetAddress.getByName(host) }.getOrNull()
        }
        val parts = host.split('.')
        if (parts.size != 4) return null
        val octets = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        return InetAddress.getByAddress(octets.map(Int::toByte).toByteArray())
    }

    fun normalize(value: String): String? = parse(value)?.hostAddress
}
