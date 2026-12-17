package io.github.all2next.vpn.shared.model

enum class IpAddressProbeSource(val displayName: String) {
    IPIFY("ipify"),
    IPLARK("IPLark"),
    ICANHAZIP("icanhazip")
}

enum class AsnSource(val title: String) {
    CLOUD("Google Cloud / Azure 网段"),
    LOCAL("本地 ASN 库（DB-IP）"),
    REMOTE("远程 API 查询")
}

enum class RegionSource(val title: String) {
    NAME("节点字串匹配"),
    LOCAL("本地 GeoIP 查询"),
    REMOTE("远程 API 查询")
}

data class IpLookupSettings(
    val regionOrder: List<RegionSource> = RegionSource.entries,
    val regionSources: Set<RegionSource> = setOf(RegionSource.LOCAL, RegionSource.REMOTE),
    val cdn: Boolean = true,
    val asn: Boolean = true,
    val asnOrder: List<AsnSource> = AsnSource.entries,
    val preferIpv6: Boolean = false,
    val cdnFirst: Boolean = true,
    val cdnBrand: Boolean = true,
    val asnLocal: Boolean = true,
    val cloudRanges: Boolean = true,
    val asnRemote: Boolean = true
) {
    val region: Boolean get() = regionSources.isNotEmpty()

    fun enabled(source: AsnSource) = when (source) {
        AsnSource.CLOUD -> cloudRanges
        AsnSource.LOCAL -> asnLocal
        AsnSource.REMOTE -> asnRemote
    }
}

/** 入口和出口共用地址类型和超时，探针来源仅用于出口检测。 */
data class IpAddressTestSettings(
    val ipv4Enabled: Boolean = true,
    val ipv6Enabled: Boolean = true,
    val enabledProbeSources: Set<IpAddressProbeSource> = IpAddressProbeSource.entries.toSet(),
    val probeOrder: List<IpAddressProbeSource> = IpAddressProbeSource.entries,
    val timeoutSeconds: Int = 8,
    val entry: IpLookupSettings = IpLookupSettings(),
    val exit: IpLookupSettings = IpLookupSettings()
) {
    fun normalized(): IpAddressTestSettings = copy(
        ipv4Enabled = ipv4Enabled || !ipv6Enabled,
        enabledProbeSources = enabledProbeSources.ifEmpty { setOf(IpAddressProbeSource.IPIFY) },
        timeoutSeconds = timeoutSeconds.coerceIn(MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS)
    )

    fun withIpv4Enabled(enabled: Boolean): IpAddressTestSettings =
        if (!enabled && !ipv6Enabled) this else copy(ipv4Enabled = enabled).normalized()

    fun withIpv6Enabled(enabled: Boolean): IpAddressTestSettings =
        if (!enabled && !ipv4Enabled) this else copy(ipv6Enabled = enabled).normalized()

    fun withProbeSourceEnabled(source: IpAddressProbeSource, enabled: Boolean): IpAddressTestSettings {
        val updated = if (enabled) enabledProbeSources + source else enabledProbeSources - source
        return if (updated.isEmpty()) this else copy(enabledProbeSources = updated).normalized()
    }

    companion object {
        const val MIN_TIMEOUT_SECONDS = 3
        const val MAX_TIMEOUT_SECONDS = 15
        val DEFAULT = IpAddressTestSettings()
    }
}
