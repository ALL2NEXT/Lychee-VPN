package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.*
import org.junit.Test

import io.github.all2next.vpn.core.platform.vpn.TunProvider

class CoreRegistryTest {
    private class Backend(
        override val id: ProxyCore,
        protocols: Set<NodeType>,
        private val nodeSupport: (Node) -> Boolean = { true }
    ) : CoreBackend {
        override fun validate(context: Context, config: String) = error("No native runner in registry tests")
        override val capabilities = CoreCapabilities(protocols)
        override fun supports(node: Node): Boolean =
            node.type in capabilities.protocols && nodeSupport(node)
        override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore = error("unused")
        override suspend fun start(context: Context, scope: CoroutineScope, prepared: PreparedCore,
            tunProvider: TunProvider?, onFailure: (String) -> Unit): CoreSession = error("unused")
    }
    @Test fun registeredXrayBackendParticipatesWithoutDispatchBranches() {
        val xray = Backend(ProxyCore.XRAY, setOf(NodeType.TROJAN))
        val registry = CoreRegistry(listOf(Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS)), xray))
        val node = Node("id", "node", NodeType.TROJAN, "example.com", 443, "")
        assertSame(xray, registry.resolve(ProxyCore.XRAY, node))
        assertEquals(listOf(ProxyCore.XRAY), registry.availableFor(NodeType.TROJAN))
    }
    @Test fun missingBackendFailsInsteadOfSilentlyUsingSingBox() {
        val registry = CoreRegistry(emptyList())
        try { registry.backend(ProxyCore.XRAY); fail("Missing core must fail") }
        catch (error: IllegalStateException) { assertTrue(error.message!!.contains("Xray")) }
    }
    @Test fun assignmentsAllowExplicitCoreSelection() {
        val settings = ProtocolCoreSettings(
            assignments = mapOf(
                NodeType.VLESS to CoreSelectionMode.XRAY,
                NodeType.TROJAN to CoreSelectionMode.XRAY
            )
        )
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.VLESS))
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.TROJAN))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.TUIC))
    }

    @Test fun autoPrefersSingBoxWhenBothBackendsSupportNode() {
        val singBox = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS))
        val xray = Backend(ProxyCore.XRAY, setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(singBox, xray))
        val node = Node("both", "node", NodeType.VLESS, "example.com", 443, "")

        assertSame(singBox, registry.resolve(CoreSelectionMode.AUTO, node))
    }

    @Test fun autoChoosesPerNodeAndFallsBackToXrayOnlyWhenSingBoxDoesNotSupportIt() {
        val singBox = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS)) { it.id != "xray-only" }
        val xray = Backend(ProxyCore.XRAY, setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(singBox, xray))
        val both = Node("both", "both", NodeType.VLESS, "example.com", 443, "")
        val xrayOnly = Node("xray-only", "xray", NodeType.VLESS, "example.com", 443, "")

        assertEquals(ProxyCore.SING_BOX, registry.resolve(CoreSelectionMode.AUTO, both).id)
        assertEquals(ProxyCore.XRAY, registry.resolve(CoreSelectionMode.AUTO, xrayOnly).id)
    }

    @Test fun explicitCoreDoesNotFallbackToTheOtherBackend() {
        val singBox = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS)) { it.id != "xray-only" }
        val xray = Backend(ProxyCore.XRAY, setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(singBox, xray))
        val node = Node("xray-only", "xray", NodeType.VLESS, "example.com", 443, "")

        try {
            registry.resolve(CoreSelectionMode.SING_BOX, node)
            fail("Manual sing-box selection must keep its compatibility error")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.contains("sing-box"))
        }
    }

    @Test fun everyBackendMustExposeTheHevSocksInbound() {
        val backend = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(backend))
        assertSame(backend, registry.backend(ProxyCore.SING_BOX))
        assertTrue(backend.capabilities.socks5Inbound)
    }
}
