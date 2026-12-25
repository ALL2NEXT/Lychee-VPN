package io.github.all2next.vpn.shared.model

data class VpnInboundModePresentation(
    val name: String,
    val source: String,
    val language: String,
    val feature: String
) {
    val description: String get() = "$source · $language · $feature"
    val summary: String get() = "$name · $description"
}

enum class VpnInboundMode(val presentation: VpnInboundModePresentation) {
    HEV(VpnInboundModePresentation("HEV", "Heiher", "C", "高性能")),
    SING_TUN(VpnInboundModePresentation("sing-tun", "sing-box", "Go", "原生集成"));

    val displayName: String get() = presentation.name

    val usesCoreTun: Boolean get() = this != HEV
}

data class VpnInboundSettings(
    val mode: VpnInboundMode = VpnInboundMode.HEV
)

/** 局域网入站配置；核心仅在 VPN 运行期间加载该监听器。 */
data class LanInboundSettings(
    val enabled: Boolean = false,
    val port: Int = DEFAULT_PORT,
    val username: String = DEFAULT_USERNAME,
    val password: String = "",
    val proxyMode: ProxyMode = ProxyMode.SMART
) {
    companion object {
        const val DEFAULT_PORT = 10808
        const val DEFAULT_USERNAME = "proxy"
    }
}
