package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ProtocolCoreSettingsTest {
    @Test
    fun dualCoreProtocolsDefaultToAutoAndSingleCoreProtocolsKeepTheirCore() {
        val settings = ProtocolCoreSettings()

        assertEquals("自动选择", CoreSelectionMode.AUTO.displayName)
        ProtocolCoreSettings.DUAL_CORE_PROTOCOLS.forEach { nodeType ->
            assertEquals(CoreSelectionMode.AUTO, settings.selectionModeFor(nodeType))
        }
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.MASQUE))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.ANYTLS))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.TUIC))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.NAIVE))
    }

    @Test
    fun displaysEveryRealNodeProtocol() {
        assertEquals(
            NodeType.entries.filterNot { it == NodeType.UNKNOWN },
            ProtocolCoreSettings.DISPLAY_PROTOCOLS
        )
        assertFalse(ProtocolCoreSettings.DISPLAY_PROTOCOLS.contains(NodeType.UNKNOWN))
        assertEquals(
            listOf(
                NodeType.VLESS,
                NodeType.VMESS,
                NodeType.TROJAN,
                NodeType.HYSTERIA2,
                NodeType.MASQUE,
                NodeType.WIREGUARD,
                NodeType.SHADOWSOCKS,
                NodeType.SOCKS,
                NodeType.HTTP
            ),
            ProtocolCoreSettings.XRAY_CAPABLE_PROTOCOLS
        )
    }

    @Test
    fun explicitAssignmentsOverrideProtocolDefaults() {
        val settings = ProtocolCoreSettings(
            assignments = mapOf(
                NodeType.VLESS to CoreSelectionMode.XRAY,
                NodeType.VMESS to CoreSelectionMode.SING_BOX,
                NodeType.HYSTERIA2 to CoreSelectionMode.XRAY
            )
        )

        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.VLESS))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.VMESS))
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.HYSTERIA2))
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.MASQUE))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.ANYTLS))
    }
}
