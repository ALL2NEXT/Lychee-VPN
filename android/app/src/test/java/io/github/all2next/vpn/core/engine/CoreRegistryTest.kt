package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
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
    private fun node(type: NodeType) = Node("id", "node", type, "example.com", 443, "")

    @Test fun singBoxIsPreferredForEveryProtocol() {
        val protocols = NodeType.entries.toSet()
        val singBox = Backend(ProxyCore.SING_BOX, protocols)
        val xray = Backend(ProxyCore.XRAY, protocols)
        val registry = CoreRegistry(listOf(singBox, xray))
        for (type in protocols) assertSame(singBox, registry.resolve(node(type)))
        for (type in protocols) assertEquals(ProxyCore.SING_BOX, registry.preferredCore(node(type)))
    }

    @Test fun onlyVlessFallsBackToXrayWhenSingBoxRejectsIt() {
        val protocols = NodeType.entries.toSet()
        val singBox = Backend(ProxyCore.SING_BOX, protocols) { it.type != NodeType.VLESS }
        val xray = Backend(ProxyCore.XRAY, protocols)
        val registry = CoreRegistry(listOf(singBox, xray))
        assertSame(xray, registry.resolve(node(NodeType.VLESS)))
        assertEquals(ProxyCore.XRAY, registry.preferredCore(node(NodeType.VLESS)))
        for (type in protocols - NodeType.VLESS) {
            assertSame(singBox, registry.resolve(node(type)))
            val rejectedSingBox = Backend(ProxyCore.SING_BOX, protocols) { false }
            assertThrows(CoreSelectionFailure::class.java) {
                CoreRegistry(listOf(rejectedSingBox, xray)).resolve(node(type))
            }
        }
        val noSingBox = CoreRegistry(listOf(xray))
        assertThrows(CoreSelectionFailure::class.java) { noSingBox.resolve(node(NodeType.TROJAN)) }
        assertSame(xray, noSingBox.resolve(node(NodeType.VLESS)))
    }

    @Test fun missingOrIncompatibleBackendNeverFallsBack() {
        val node = node(NodeType.VLESS)
        val singBoxRejects = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS)) { false }
        val xrayRejects = Backend(ProxyCore.XRAY, setOf(NodeType.VLESS)) { false }
        for (backends in listOf(
            listOf(singBoxRejects),
            listOf(singBoxRejects, xrayRejects),
            listOf(xrayRejects)
        )) {
            assertThrows(CoreSelectionFailure::class.java) { CoreRegistry(backends).resolve(node) }
        }
    }

    @Test fun everyBackendMustExposeTheHevSocksInbound() {
        val backend = Backend(ProxyCore.SING_BOX, setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(backend))
        assertSame(backend, registry.backend(ProxyCore.SING_BOX))
        assertTrue(backend.capabilities.socks5Inbound)
    }
}
