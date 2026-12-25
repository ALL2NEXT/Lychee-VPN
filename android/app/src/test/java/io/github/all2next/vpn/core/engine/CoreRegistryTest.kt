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
        protocols: Set<NodeType>,
        private val nodeSupport: (Node) -> Boolean = { true }
    ) : CoreBackend {
        override val id = ProxyCore.SING_BOX
        override fun validate(context: Context, config: String) = error("No native runner in registry tests")
        override val capabilities = CoreCapabilities(protocols)
        override fun supports(node: Node): Boolean =
            node.type in capabilities.protocols && nodeSupport(node)
        override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore = error("unused")
        override suspend fun start(context: Context, scope: CoroutineScope, prepared: PreparedCore,
            tunProvider: TunProvider?, onFailure: (String) -> Unit): CoreSession = error("unused")
    }
    private fun node(type: NodeType) = Node("id", "node", type, "example.com", 443, "")

    @Test fun resolvesEveryProtocolThroughSingBox() {
        val protocols = NodeType.entries.toSet()
        val singBox = Backend(protocols)
        val registry = CoreRegistry(listOf(singBox))
        for (type in protocols) assertSame(singBox, registry.resolve(node(type)))
    }

    @Test fun incompatibleNodeIsRejectedWithoutFallback() {
        val node = node(NodeType.VLESS)
        val rejects = Backend(setOf(NodeType.VLESS)) { false }
        assertThrows(CoreSelectionFailure::class.java) {
            CoreRegistry(listOf(rejects)).resolve(node)
        }
    }

    @Test fun requiresExactlyOneSingBoxBackend() {
        assertThrows(IllegalArgumentException::class.java) { CoreRegistry(emptyList()) }
        val backend = Backend(setOf(NodeType.VLESS))
        val registry = CoreRegistry(listOf(backend))
        assertSame(backend, registry.backend())
        assertTrue(backend.capabilities.socks5Inbound)
    }
}
