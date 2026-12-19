package io.github.all2next.vpn.shared.model

/** Android 上用于处理代理协议的运行核心。 */
enum class ProxyCore(val displayName: String) {
    SING_BOX("sing-box"),
    XRAY("Xray")
}

internal val NodeType.proxyCore: ProxyCore
    get() = if (this == NodeType.VLESS) ProxyCore.XRAY else ProxyCore.SING_BOX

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
