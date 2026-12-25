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
    private class RecordingBackend : CoreBackend {
        override val id = ProxyCore.SING_BOX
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

    @Test fun configFailureIsWrappedWithoutRetry() = runBlocking {
        val backend = RecordingBackend()
        val registry = CoreRegistry(listOf(backend))
        backend.failure = ConfigFailure(backend.id, "CONFIG_VALIDATION_FAILED", "invalid password: [REDACTED]")
        val failure = runCatching { registry.prepare(context, request) }.exceptionOrNull()
        assertTrue(failure is CoreSelectionFailure)
        assertTrue(failure!!.message!!.contains("CONFIG_VALIDATION_FAILED"))
        assertFalse(failure.message!!.contains("test-secret"))
        assertEquals(1, backend.calls)
        backend.failure = java.net.SocketTimeoutException()
        assertTrue(runCatching { registry.prepare(context, request) }.exceptionOrNull() is java.net.SocketTimeoutException)
        assertEquals(2, backend.calls)
    }
}
