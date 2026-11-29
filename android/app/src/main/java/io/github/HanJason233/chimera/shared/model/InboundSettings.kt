package io.github.HanJason233.chimera.shared.model
import io.github.HanJason233.chimera.shared.model.ProxyMode

enum class VpnInboundMode(
    val displayName: String,
    private val core: ProxyCore? = null,
    val singBoxStack: String? = null
) {
    HEV("HEV（TUN2SOCKS）"),
    SING_BOX_GVISOR("TUN（gVisor）", ProxyCore.SING_BOX, "gvisor"),
    SING_BOX_SYSTEM("TUN（system）", ProxyCore.SING_BOX, "system"),
    SING_BOX_MIXED("TUN（mixed）", ProxyCore.SING_BOX, "mixed"),
    XRAY_TUN("TUN（Xray 内置）", ProxyCore.XRAY);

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
        const val DEFAULT_USERNAME = "chimera"
    }
}
