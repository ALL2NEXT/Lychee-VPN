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
        override val capabilities = CoreCapabilities(setOf(NodeType.SOCKS, NodeType.VLESS))
        var failure: Throwable? = null
        var calls = 0
        override fun supports(node: Node) = node.type in capabilities.protocols
        override suspend fun prepare(context: Context, request: CoreRequest): PreparedCore {
            calls++
            failure?.let { throw it }
            return PreparedCore(id, request, id.name)
        }

        override suspend fun start(context: Context, scope: CoroutineScope, prepared: PreparedCore,
            tunProvider: TunProvider?, onFailure: (String) -> Unit): CoreSession = error("prepare started a session")
    }

    @Test fun neverRetriesOnAnotherCore() = runBlocking {
        val a = RecordingBackend(ProxyCore.SING_BOX)
        val b = RecordingBackend(ProxyCore.XRAY)
        val registry = CoreRegistry(listOf(a, b))
        a.failure = ConfigFailure(a.id, "CONFIG_VALIDATION_FAILED", "invalid password: test-secret")
        val failure = runCatching { registry.prepare(context, request) }.exceptionOrNull()
        assertTrue(failure!!.message!!.contains("CONFIG_VALIDATION_FAILED"))
        assertFalse(failure.message!!.contains("test-secret"))
        a.failure = java.net.SocketTimeoutException()
        assertTrue(runCatching { registry.prepare(context, request) }.exceptionOrNull() is java.net.SocketTimeoutException)
        assertEquals(0, b.calls)
    }
}
