package io.github.all2next.vpn.shared.model

/**
 * 节点协议类型
 */
enum class NodeType(val protocol: String) {
    VLESS("vless"),
    VMESS("vmess"),
    TROJAN("trojan"),
    HYSTERIA("hysteria"),
    HYSTERIA2("hysteria2"),
    ANYTLS("anytls"),
    TUIC("tuic"),
    NAIVE("naive"),
    WIREGUARD("wireguard"),
    MASQUE("masque"),
    SHADOWSOCKS("ss"),
    SOCKS("socks"),
    HTTP("http"),
    UNKNOWN("unknown")
}
