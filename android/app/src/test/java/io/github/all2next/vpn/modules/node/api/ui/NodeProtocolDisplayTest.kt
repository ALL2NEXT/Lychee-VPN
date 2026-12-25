package io.github.all2next.vpn.modules.node.api.ui

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType

class NodeProtocolDisplayTest {
    @Test
    fun displaysProtocolSecurityAndTransportTogether() {
        assertEquals(
            "vless+reality+tcp",
            node(
                NodeType.VLESS,
                "vless://id@example.com:443?security=reality&type=tcp"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
        assertEquals(
            "hy2+tls+quic",
            node(
                NodeType.HYSTERIA2,
                "hy2://password@example.com:443?insecure=0"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
    }

    @Test
    fun explicitlyDisplaysMissingSecurityForVlessAndVmess() {
        assertEquals(
            "vless+none+ws",
            node(
                NodeType.VLESS,
                "vless://id@example.com:80?security=none&type=websocket"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
        assertEquals(
            "vless+none+grpc",
            node(
                NodeType.VLESS,
                "vless://id@example.com:80?type=gun"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
        assertEquals(
            "vless+none+xhttp",
            node(
                NodeType.VLESS,
                "vless://id@example.com:80?security=none&type=xhttp"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
        assertEquals(
            "vmess+tls+ws",
            node(
                NodeType.VMESS,
                vmessLink("""{"add":"example.com","port":"443","id":"id","tls":"tls","net":"ws"}""")
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
    }

    @Test
    fun displaysIntrinsicSecurityAndTransportForModernProtocols() {
        assertEquals("trojan+tls+tcp", node(NodeType.TROJAN, "trojan://password@example.com").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("anytls+tls+tcp", node(NodeType.ANYTLS, "anytls://password@example.com").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("tuic+tls+quic", node(NodeType.TUIC, "tuic://id:password@example.com").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("naive+tls+h2", node(NodeType.NAIVE, "naive+https://user:password@example.com").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("naive+tls+quic", node(NodeType.NAIVE, "naive+https://user:password@example.com?quic=1").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("wg+udp", node(NodeType.WIREGUARD, "wireguard://key@example.com:51820").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals("http+tls+tcp", node(NodeType.HTTP, "https://example.com").protocolDisplayLabel(FULL_DISPLAY))
    }

    @Test
    fun preservesSocksSubtypeAndShadowsocksPluginTransport() {
        assertEquals("socks4a+none+tcp", node(NodeType.SOCKS, "socks4a://example.com").protocolDisplayLabel(FULL_DISPLAY))
        assertEquals(
            "ss+ws",
            node(
                NodeType.SHADOWSOCKS,
                "ss://YWVzLTEyOC1nY206dGVzdA@example.com:443?plugin=v2ray-plugin%3Bmode%3Dwebsocket"
            ).protocolDisplayLabel(FULL_DISPLAY)
        )
    }

    @Test
    fun independentlyControlsEveryDisplayLayer() {
        val realityNode = node(
            NodeType.VLESS,
            "vless://id@example.com:443?security=reality&type=tcp"
        )
        assertEquals(
            "reality+tcp",
            realityNode.protocolDisplayLabel(FULL_DISPLAY.copy(showProtocol = false))
        )
        assertEquals(
            "vless+tcp",
            realityNode.protocolDisplayLabel(FULL_DISPLAY.copy(showSecurity = false))
        )
        assertEquals(
            "vless+reality",
            realityNode.protocolDisplayLabel(FULL_DISPLAY.copy(showTransport = false))
        )
        assertEquals(
            "",
            realityNode.protocolDisplayLabel(
                NodeDisplaySettings(
                    showProtocol = false,
                    showSecurity = false,
                    showTransport = false
                )
            )
        )
    }

    @Test
    fun hidesTheLabelByDefault() {
        assertEquals(
            "",
            node(
                NodeType.VLESS,
                "vless://id@example.com:443?security=reality&type=tcp"
            ).protocolDisplayLabel()
        )
    }

    private fun node(type: NodeType, rawLink: String) = Node(
        id = type.protocol,
        name = type.protocol,
        type = type,
        server = "example.com",
        port = 443,
        rawLink = rawLink
    )

    private fun vmessLink(json: String): String =
        "vmess://${Base64.getEncoder().withoutPadding().encodeToString(json.toByteArray())}"

    private companion object {
        val FULL_DISPLAY = NodeDisplaySettings(
            showProtocol = true,
            showSecurity = true,
            showTransport = true
        )
    }
}
