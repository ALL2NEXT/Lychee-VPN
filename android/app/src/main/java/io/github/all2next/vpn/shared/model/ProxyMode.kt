package io.github.all2next.vpn.shared.model

enum class ProxyMode(val clashMode: String) {
    DIRECT("Direct"),
    RULE("Rule"),
    GLOBAL("Global")
}

/** One native mode per instance. Equal modes and phone-only sessions use standard names. */
internal data class RoutingModes(val phone: ProxyMode, val lan: ProxyMode? = null) {
    val name: String
        get() = if (lan == null || lan == phone) phone.clashMode else "${phone.clashMode}-${lan.clashMode}"

    companion object {
        fun combinations(withLan: Boolean) = ProxyMode.entries.flatMap { phone ->
            if (withLan) ProxyMode.entries.map { RoutingModes(phone, it) } else listOf(RoutingModes(phone))
        }
    }
}
