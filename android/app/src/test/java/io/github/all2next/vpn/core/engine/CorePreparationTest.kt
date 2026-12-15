package io.github.all2next.vpn.core.engine

import android.app.Application
import android.content.Context
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import io.github.all2next.vpn.shared.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class CorePreparationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val primary = Node("main", "main", NodeType.SOCKS, "edge.example", 1080, "socks://edge.example:1080")
    private val request = CoreRequest(primary, 20800)
    private class RecordingBackend(override val id: ProxyCore) : CoreBackend {
        override fun validate(context: Context, config: String) = error("No native runner in registry tests")
        override val capabilities = CoreCapabilities(setOf(NodeType.SOCKS))
        var failure: Throwable? = null
        var calls = 0
        override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore {
            calls++
            failure?.let { throw it }
            if (request.node.id == "bad" || request.outboundNodes.any { it.id == "conflict" }) {
                throw ConfigFailure(id, "CONFIG_VALIDATION_FAILED", "invalid password: test-secret")
            }
            return PreparedCore(id, request, id.name)
        }

        override suspend fun start(context: Context, scope: CoroutineScope, prepared: PreparedCore,
            tunProvider: TunProvider?, onFailure: (String) -> Unit): CoreSession = error("prepare started a session")
    }

    @Test fun onlyAutoRetriesConfigurationFailures() = runBlocking {
        val a = RecordingBackend(ProxyCore.SING_BOX)
        val b = RecordingBackend(ProxyCore.XRAY)
        val registry = CoreRegistry(listOf(a, b))
        a.failure = ConfigFailure(a.id, "CONFIG_VALIDATION_FAILED", "invalid password: test-secret")
        assertEquals(b.id, registry.prepare(context, CoreSelectionMode.AUTO, request).core)
        assertEquals(1, a.calls)
        val manual = runCatching { registry.prepare(context, CoreSelectionMode.SING_BOX, request) }.exceptionOrNull()
        assertTrue(manual!!.message!!.contains("CONFIG_VALIDATION_FAILED"))
        assertFalse(manual.message!!.contains("test-secret"))
        a.failure = java.net.SocketTimeoutException()
        assertTrue(runCatching { registry.prepare(context, CoreSelectionMode.AUTO, request) }.exceptionOrNull() is java.net.SocketTimeoutException)
        assertEquals(1, b.calls)
    }

    @Test fun isolateBadAndConflictingBackupsAndKeepProbeMapping() = runBlocking {
        val backend = RecordingBackend(ProxyCore.SING_BOX)
        val settings = VpnRuntimeSettings(ProxyMode.GLOBAL, IpFamilyRoutingSettings(), 0, 0, ProtocolCoreSettings())
        val backups = listOf("bad", "valid", "conflict").map { primary.copy(id = it) }
        val factory = VpnSessionFactory(CoreRegistry(listOf(backend)))
        val prepared = factory.prepare(context, primary, settings, backups)
        try {
            assertEquals(listOf("main", "valid"), prepared.outboundNodes.map(Node::id))
            assertEquals(setOf("main", "valid"), prepared.core.request.failoverProbeEndpoints.keys)
        } finally {
            prepared.releasePortForBinding()
        }
    }
}
