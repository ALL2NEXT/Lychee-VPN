package io.github.all2next.vpn.shared.model

data class PreferredConnectionSettings(
    val minimumBandwidthMbps: Int = 5,
    val latencyFactorPercent: Int = 150,
    val latencyMarginMs: Int = 40,
    val latencyWeight: Int = 30,
    val bandwidthWeight: Int = 25
) {
    companion object {
        fun default() = PreferredConnectionSettings()
    }
}

internal object PreferredConnectionLimits {
    val minimumBandwidthMbps = 1..100
    val latencyFactorPercent = 100..300
    val latencyMarginMs = 0..200
    val weight = 1..100
}
