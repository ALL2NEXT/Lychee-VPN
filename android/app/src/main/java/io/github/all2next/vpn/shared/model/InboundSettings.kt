package io.github.all2next.vpn.shared.model
import io.github.all2next.vpn.shared.model.ProxyMode

data class VpnInboundModePresentation(
    val name: String,
    val source: String,
    val language: String,
    val feature: String
) {
    val description: String get() = "$source · $language · $feature"
    val summary: String get() = "$name · $description"
}

enum class VpnInboundMode(
    val presentation: VpnInboundModePresentation,
    private val core: ProxyCore? = null,
    val singBoxStack: String? = null
) {
    HEV(VpnInboundModePresentation("HEV", "Heiher", "C", "高性能")),
    SING_BOX_GVISOR(
        VpnInboundModePresentation("gVisor", "sing-box", "Go", "兼容性"),
        ProxyCore.SING_BOX,
        "gvisor"
    ),
    SING_BOX_SYSTEM(
        VpnInboundModePresentation("System", "sing-box", "Go/C", "系统栈"),
        ProxyCore.SING_BOX,
        "system"
    ),
    SING_BOX_MIXED(
        VpnInboundModePresentation("Mixed", "sing-box", "Go/C", "混合栈"),
        ProxyCore.SING_BOX,
        "mixed"
    ),
    XRAY_TUN(
        VpnInboundModePresentation("TUN", "Xray", "Go", "原生集成"),
        ProxyCore.XRAY
    );

    val displayName: String get() = presentation.name

    val usesCoreTun: Boolean get() = this != HEV

    fun supports(core: ProxyCore): Boolean = this.core == null || this.core == core
}

data class VpnInboundSettings(
    val singBox: VpnInboundMode = VpnInboundMode.HEV,
    val xray: VpnInboundMode = VpnInboundMode.HEV
) {
    init {
        require(singBox.supports(ProxyCore.SING_BOX) && xray.supports(ProxyCore.XRAY))
    }

    fun modeFor(core: ProxyCore): VpnInboundMode = when (core) {
        ProxyCore.SING_BOX -> singBox
        ProxyCore.XRAY -> xray
    }
}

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
