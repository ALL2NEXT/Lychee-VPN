package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Test

class VpnInboundModePresentationTest {
    @Test
    fun exposesConsistentNamesDescriptionsAndSummaries() {
        val expected = listOf(
            Triple(VpnInboundMode.HEV, "HEV", "Heiher · C · 高性能"),
            Triple(VpnInboundMode.SING_BOX_GVISOR, "gVisor", "sing-box · Go · 兼容性"),
            Triple(VpnInboundMode.SING_BOX_SYSTEM, "System", "sing-box · Go/C · 系统栈"),
            Triple(VpnInboundMode.SING_BOX_MIXED, "Mixed", "sing-box · Go/C · 混合栈"),
            Triple(VpnInboundMode.XRAY_TUN, "TUN", "Xray · Go · 原生集成")
        )

        expected.forEach { (mode, name, description) ->
            assertEquals(name, mode.displayName)
            assertEquals(description, mode.presentation.description)
            assertEquals("$name · $description", mode.presentation.summary)
        }
    }

    @Test
    fun retainsCoreSupportAndStackMappings() {
        assertEquals(
            listOf(VpnInboundMode.HEV, VpnInboundMode.SING_BOX_GVISOR, VpnInboundMode.SING_BOX_SYSTEM, VpnInboundMode.SING_BOX_MIXED),
            VpnInboundMode.entries.filter { it.supports(ProxyCore.SING_BOX) }
        )
        assertEquals(
            listOf(VpnInboundMode.HEV, VpnInboundMode.XRAY_TUN),
            VpnInboundMode.entries.filter { it.supports(ProxyCore.XRAY) }
        )
        assertEquals("gvisor", VpnInboundMode.SING_BOX_GVISOR.singBoxStack)
        assertEquals("system", VpnInboundMode.SING_BOX_SYSTEM.singBoxStack)
        assertEquals("mixed", VpnInboundMode.SING_BOX_MIXED.singBoxStack)
    }
}
