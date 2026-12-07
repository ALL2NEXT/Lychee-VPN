package io.github.all2next.vpn.shared.model

/** Android 上用于处理代理协议的运行核心。 */
enum class ProxyCore(val displayName: String) {
    SING_BOX("sing-box"),
    XRAY("Xray")
}

/** 策略按节点选择运行核心；ProxyCore 始终表示实际运行的核心。 */
enum class CoreSelectionMode(val displayName: String, val core: ProxyCore? = null) {
    AUTO("自动选择"),
    SING_BOX("sing-box", ProxyCore.SING_BOX),
    XRAY("Xray", ProxyCore.XRAY)
}

/**
 * 按协议保存核心选择。
 */
data class ProtocolCoreSettings(
    val assignments: Map<NodeType, CoreSelectionMode> = emptyMap()
) {
    fun selectionModeFor(type: NodeType): CoreSelectionMode = assignments[type] ?: when {
        type in DUAL_CORE_PROTOCOLS -> CoreSelectionMode.AUTO
        type == NodeType.MASQUE -> CoreSelectionMode.XRAY
        else -> CoreSelectionMode.SING_BOX
    }

    companion object {
        /** 核心选择器中展示的真实节点协议；UNKNOWN 仅用于解析失败时兜底。 */
        val DISPLAY_PROTOCOLS: List<NodeType> = NodeType.entries.filterNot {
            it == NodeType.UNKNOWN
        }

        val XRAY_CAPABLE_PROTOCOLS: List<NodeType> = listOf(
            NodeType.VLESS,
            NodeType.VMESS,
            NodeType.TROJAN,
            NodeType.HYSTERIA2,
            NodeType.MASQUE,
            NodeType.WIREGUARD,
            NodeType.SHADOWSOCKS,
            NodeType.SOCKS,
            NodeType.HTTP
        )

        /** sing-box 与 Xray 当前同时声明支持的协议。 */
        val DUAL_CORE_PROTOCOLS: List<NodeType> = XRAY_CAPABLE_PROTOCOLS.filterNot {
            it == NodeType.MASQUE
        }
    }
}
