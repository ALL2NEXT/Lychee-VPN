package io.github.all2next.vpn.shared.model

/** Android 上用于处理代理协议的运行核心。 */
enum class ProxyCore(val displayName: String) {
    SING_BOX("sing-box"),
    XRAY("Xray")
}

/**
 * 节点协议的内核候选顺序。非 VLESS 固定使用 sing-box；VLESS 优先使用 sing-box，
 * 只有在 sing-box 无法无损支持其传输层、安全层或扩展参数时才回退到 Xray。
 */
internal val NodeType.coreCandidates: List<ProxyCore>
    get() = if (this == NodeType.VLESS) listOf(ProxyCore.SING_BOX, ProxyCore.XRAY)
    else listOf(ProxyCore.SING_BOX)

internal val XRAY_CAPABLE_PROTOCOLS = setOf(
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
