package io.github.all2next.vpn.shared.model

/** 优选连接的达标标准：带宽达到最低要求即连接。 */
data class PreferredConnectionSettings(
    val minBandwidthMbps: Int = 5
) {
    companion object {
        fun default() = PreferredConnectionSettings()
    }
}

internal object PreferredConnectionLimits {
    val minBandwidthMbps = 1..1000
}
