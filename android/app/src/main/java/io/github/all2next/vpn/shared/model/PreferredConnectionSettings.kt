package io.github.all2next.vpn.shared.model

data class PreferredConnectionSettings(
    val tcpingWeight: Int = 15,
    val urlTestWeight: Int = 15,
    val bandwidthWeight: Int = 25
) {
    companion object {
        fun default() = PreferredConnectionSettings()
    }
}

internal object PreferredConnectionLimits {
    val weight = 1..100
}
