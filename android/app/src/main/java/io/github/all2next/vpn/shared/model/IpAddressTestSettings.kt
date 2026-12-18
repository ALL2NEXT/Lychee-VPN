package io.github.all2next.vpn.shared.model

enum class IpAddressProbeSource(val displayName: String) {
    IPWHOIS("ipwho.is"),
    IPLARK("IPLark")
}

/** 入口和出口共用地址类型和超时。 */
data class IpAddressTestSettings(
    val ipv4Enabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val timeoutSeconds: Int = 8,
    val preferIpv6: Boolean = false
) {
    fun normalized(): IpAddressTestSettings = copy(
        ipv4Enabled = ipv4Enabled || !ipv6Enabled,
        timeoutSeconds = timeoutSeconds.coerceIn(MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS)
    )

    fun withIpv4Enabled(enabled: Boolean): IpAddressTestSettings =
        if (!enabled && !ipv6Enabled) this else copy(ipv4Enabled = enabled).normalized()

    fun withIpv6Enabled(enabled: Boolean): IpAddressTestSettings =
        if (!enabled && !ipv4Enabled) this else copy(ipv6Enabled = enabled).normalized()

    companion object {
        const val MIN_TIMEOUT_SECONDS = 3
        const val MAX_TIMEOUT_SECONDS = 15
        val DEFAULT = IpAddressTestSettings()
    }
}
