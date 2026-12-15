package io.github.all2next.vpn.modules.node.api.ui

import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.CoreSelectionMode

/** 生成“协议+安全层+传输方式+核心选择策略”节点标签，存在的层级始终完整展示。 */
internal fun Node.protocolDisplayLabel(
    settings: NodeDisplaySettings = NodeDisplaySettings(),
    coreSettings: ProtocolCoreSettings = ProtocolCoreSettings()
): String {
    val protocol = protocolDisplayName(type)

    val layers = displayLayers()

    return listOfNotNull(
        protocol.takeIf { settings.showProtocol },
        layers.security?.takeIf { settings.showSecurity },
        layers.transport?.takeIf { settings.showTransport },
        coreSettings.selectionModeFor(type).displayLabel().takeIf { settings.showCore }
    ).joinToString("+")
}

/** 按节点标签设置生成节点列表中的协议、安全层、传输方式和核心选择策略标签。 */
internal fun Node.nodeListProtocolLabel(
    settings: NodeDisplaySettings = NodeDisplaySettings(),
    coreSettings: ProtocolCoreSettings = ProtocolCoreSettings()
): String {
    val layers = displayLayers()
    val protocol = if (type == NodeType.SOCKS) {
        socksProtocolLabel()
    } else {
        type.name
    }
    return buildList {
        protocol.takeIf { settings.showProtocol }?.let(::add)
        layers.transport?.takeIf { settings.showTransport }?.let(::add)
        layers.security?.takeIf { settings.showSecurity }?.let(::add)
        coreSettings.selectionModeFor(type).displayLabel().takeIf { settings.showCore }?.let(::add)
    }.joinToString(" / ")
}

private fun Node.protocolDisplayName(type: NodeType): String = when (type) {
    NodeType.VLESS -> "vless"
    NodeType.VMESS -> "vmess"
    NodeType.TROJAN -> "trojan"
    NodeType.HYSTERIA -> "hy"
    NodeType.HYSTERIA2 -> "hy2"
    NodeType.ANYTLS -> "anytls"
    NodeType.TUIC -> "tuic"
    NodeType.NAIVE -> "naive"
    NodeType.WIREGUARD -> "wg"
    NodeType.MASQUE -> "masque"
    NodeType.SHADOWSOCKS -> "ss"
    NodeType.SOCKS -> socksProtocolLabel()
    NodeType.HTTP -> "http"
    NodeType.UNKNOWN -> "unknown"
}

private fun Node.displayLayers(): DisplayLayers {
    val config = runCatching { spec }.getOrNull() ?: return DisplayLayers()
    val security = config.security.kind.name.lowercase()
    return when (val p = config.protocol) {
        is WireGuard -> DisplayLayers(transport = "udp")
        is Shadowsocks -> shadowsocksLayers(p)
        is Hysteria, is Hysteria2, is Tuic, is Masque -> DisplayLayers(security, "quic")
        is Naive -> DisplayLayers(security, if (p.quic == true) "quic" else "h2")
        else -> DisplayLayers(security, normalizeTransport(config.transport?.network?.name) ?: "tcp")
    }
}

private fun CoreSelectionMode.displayLabel(): String = when (this) {
    CoreSelectionMode.AUTO -> "auto"
    CoreSelectionMode.SING_BOX -> "sing-box"
    CoreSelectionMode.XRAY -> "xray"
}

private data class DisplayLayers(
    val security: String? = null,
    val transport: String? = null
)

private fun shadowsocksLayers(p: Shadowsocks): DisplayLayers {
    val plugin = p.plugin?.let { (it + ";" + p.pluginOptions.orEmpty()).lowercase() }
        ?: return DisplayLayers(transport = "tcp")
    return when {
        plugin.startsWith("v2ray-plugin") -> {
            val mode = plugin.split(';')
                .firstOrNull { it.startsWith("mode=") }
                ?.substringAfter('=')
            DisplayLayers(transport = normalizeTransport(mode ?: "ws"))
        }
        plugin.startsWith("shadow-tls") -> DisplayLayers(security = "tls", transport = "tcp")
        plugin.startsWith("obfs-local") || plugin.startsWith("simple-obfs") -> {
            val obfs = plugin.split(';')
                .firstOrNull { it.startsWith("obfs=") }
                ?.substringAfter('=')
                ?.takeIf { it == "http" || it == "tls" }
            DisplayLayers(transport = obfs ?: "plugin")
        }
        else -> DisplayLayers(transport = "plugin")
    }
}

private fun Node.socksProtocolLabel() =
    "socks" + (runCatching { (spec.protocol as Socks).version }.getOrNull() ?: "5")

private fun normalizeTransport(rawValue: String?): String? = when (rawValue?.trim()?.lowercase()) {
    null, "" -> null
    "none", "raw", "tcp" -> "tcp"
    "websocket" -> "ws"
    "gun" -> "grpc"
    "http", "h2" -> "h2"
    "http-upgrade", "httpupgrade" -> "httpupgrade"
    "splithttp", "split-http", "xhttp" -> "xhttp"
    "mkcp" -> "kcp"
    else -> rawValue.trim().lowercase()
}
