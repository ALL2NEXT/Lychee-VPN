package io.github.all2next.vpn.modules.node.location

import java.net.Inet6Address
import java.net.InetAddress

internal fun parseNumericAddress(value: String): InetAddress? {
    val address = value.trim().removePrefix("[").removeSuffix("]")
    if (address.isBlank() || '%' in address) return null
    val looksLikeIpv4 = address.count { it == '.' } == 3 && ':' !in address
    val looksLikeIpv6 = ':' in address && address.matches(Regex("[0-9a-fA-F:.]+"))
    if (!looksLikeIpv4 && !looksLikeIpv6) return null
    if (looksLikeIpv4 && address.split('.').any { part ->
            part.isEmpty() || part.any { it !in '0'..'9' } || part.length > 3 || part.toIntOrNull()?.let { it in 0..255 } != true
        }
    ) return null
    return runCatching { InetAddress.getByName(address) }.getOrNull()
}

internal fun isPublicAddress(address: InetAddress): Boolean {
    if (
        address.isAnyLocalAddress ||
        address.isLoopbackAddress ||
        address.isLinkLocalAddress ||
        address.isSiteLocalAddress ||
        address.isMulticastAddress
    ) {
        return false
    }

    return address !is Inet6Address || (address.address[0].toInt() and 0xfe) != 0xfc
}

internal fun canQueryRemote(address: InetAddress): Boolean {
    if (!isPublicAddress(address)) return false
    val bytes = address.address
    val a = bytes[0].toInt() and 255
    val b = bytes[1].toInt() and 255
    val c = bytes[2].toInt() and 255
    if (address is Inet6Address) {
        return (a and 0xe0) == 0x20 &&
            !(a == 0x20 && b == 1 && c == 0x0d && (bytes[3].toInt() and 255) == 0xb8)
    }
    return a in 1..223 && !(a == 100 && b in 64..127) &&
        !(a == 192 && b == 0 && c in listOf(0, 2)) &&
        !(a == 198 && (b in 18..19 || (b == 51 && c == 100))) &&
        !(a == 203 && b == 0 && c == 113)
}
