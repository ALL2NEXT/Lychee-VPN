package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Test

class VpnInboundModePresentationTest {
    @Test
    fun exposesConsistentNamesDescriptionsAndSummaries() {
        val expected = listOf(
            Triple(VpnInboundMode.HEV, "HEV", "Heiher · C · 高性能"),
            Triple(VpnInboundMode.SING_TUN, "sing-tun", "sing-box · Go · 原生集成"),
            Triple(VpnInboundMode.XRAY_TUN, "TUN", "Xray · Go · 原生集成")
        )

        expected.forEach { (mode, name, description) ->
            assertEquals(name, mode.displayName)
            assertEquals(description, mode.presentation.description)
            assertEquals("$name · $description", mode.presentation.summary)
        }
    }

    @Test
    fun offersHevAndOnlyTheNativeModeForEachCore() {
        assertEquals(
            listOf(VpnInboundMode.HEV, VpnInboundMode.SING_TUN),
            VpnInboundMode.entries.filter { it.supports(ProxyCore.SING_BOX) }
        )
        assertEquals(
            listOf(VpnInboundMode.HEV, VpnInboundMode.XRAY_TUN),
            VpnInboundMode.entries.filter { it.supports(ProxyCore.XRAY) }
        )
    }
}
