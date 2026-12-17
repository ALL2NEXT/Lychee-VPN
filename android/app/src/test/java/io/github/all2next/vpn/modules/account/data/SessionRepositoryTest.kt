package io.github.all2next.vpn.modules.account.data

import com.google.gson.Gson
import io.github.all2next.vpn.core.network.auth.BackendAuthException
import io.github.all2next.vpn.modules.account.data.model.AccountLoginResponse
import io.github.all2next.vpn.modules.account.data.model.SessionTokens
import io.github.all2next.vpn.shared.model.BackendSessionRef
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

internal class MemorySessionStorage(var saved: StoredSession? = null) : SessionStorage {
    var failWrite = false
    override fun read(): StoredSession? = saved
    override fun write(session: StoredSession) {
        if (failWrite) throw IOException("storage unavailable")
        saved = session
    }
    override fun clear() { saved = null }
}

class SessionRepositoryTest {
    private val backend = "https://backend.example"
    private var wallTime = 1_800_000_000_000L
    private var elapsedTime = 0L
    private var offline = false
    private var server = backend

    private fun tokens(access: Char = 'a', refresh: Char = 'r') = SessionTokens(
        access.toString().repeat(43), refresh.toString().repeat(43), "Bearer", 900,
        Instant.ofEpochMilli(wallTime + 30 * 86_400_000L).toString(),
        Instant.ofEpochMilli(wallTime + 90 * 86_400_000L).toString()
    )

    private fun repository(
        storage: SessionStorage,
        uid: String? = null,
        refresh: (BackendSessionRef, String) -> SessionTokens = { _, _ -> error("unexpected refresh") }
    ) = SessionRepository(storage, uid, { server }, { offline }, { elapsedTime }, { wallTime }, refresh = refresh)

    @Test
    fun loginParsesTheWireResponseAndRestartOnlyRestoresTheRefreshToken() {
        val issued = tokens()
        val response = Gson().fromJson("""
            {"ok":true,"account":{"uid":"user-a","email":"user@example.test"},"session":${Gson().toJson(issued)}}
        """.trimIndent(), AccountLoginResponse::class.java)
        assertTrue(response.ok)
        val storage = MemorySessionStorage()
        val initial = repository(storage)
        initial.install(backend, response.account!!.uid, response.session!!) {}
        assertEquals(issued.accessToken, initial.accessToken(initial.state.value.ref!!))
        assertEquals(issued.refreshToken, storage.saved!!.refreshToken)
        val restarted = repository(storage, response.account.uid) { ref, refresh ->
            assertEquals("user-a", ref.uid)
            assertEquals(issued.refreshToken, refresh)
            tokens('b', 's')
        }
        assertEquals("b".repeat(43), restarted.accessToken(restarted.state.value.ref!!))
        assertEquals("s".repeat(43), storage.saved!!.refreshToken)
        val missing = repository(MemorySessionStorage(), "user-a")
        assertNull(missing.state.value.ref)
        assertEquals("session_login_required", missing.state.value.loginReason)
    }

    @Test
    fun concurrentRequestsAtTheRefreshWindowShareOneRotation() {
        val start = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val count = AtomicInteger()
        val storage = MemorySessionStorage()
        val repo = repository(storage) { _, _ ->
            count.incrementAndGet()
            start.countDown()
            check(finish.await(5, TimeUnit.SECONDS))
            tokens('b', 's')
        }
        repo.install(backend, "user-a", tokens()) {}
        elapsedTime = 871_000L
        val ref = repo.state.value.ref!!
        val callers = Executors.newFixedThreadPool(8)
        try {
            val requests = (1..8).map { callers.submit<String> { repo.accessToken(ref) } }
            assertTrue(start.await(5, TimeUnit.SECONDS))
            finish.countDown()
            assertTrue(requests.all { it.get(5, TimeUnit.SECONDS) == "b".repeat(43) })
            assertEquals(1, count.get())
            assertEquals("b".repeat(43), repo.accessToken(ref, "a".repeat(43)))
            assertEquals(1, count.get())
        } finally {
            finish.countDown()
            callers.shutdownNow()
        }
    }

    @Test
    fun temporaryErrorsAndOfflineModeRetainCredentialsButTerminalResponsesClearThem() {
        val disk = MemorySessionStorage()
        var terminal = false
        var requests = 0
        val repo = repository(disk) { _, _ ->
            requests++
            if (terminal) throw SessionRefreshException("session_revoked", terminal = true)
            throw IOException("timed out")
        }
        val issued = tokens()
        repo.install(backend, "user-a", issued) {}
        val ref = repo.state.value.ref!!
        offline = true
        assertEquals("offline_mode_enabled", assertThrows(BackendAuthException::class.java) { repo.accessToken(ref) }.code)
        assertEquals(0, requests)
        offline = false
        assertEquals("timed out", assertThrows(IOException::class.java) { repo.accessToken(ref, issued.accessToken) }.message)
        assertSame(ref, repo.state.value.ref)
        assertEquals(issued.refreshToken, disk.saved!!.refreshToken)
        terminal = true
        assertThrows(SessionRefreshException::class.java) { repo.accessToken(ref, issued.accessToken) }
        assertNull(repo.state.value.ref)
        assertNull(disk.saved)
        assertEquals("session_revoked", repo.state.value.loginReason)
    }

    @Test
    fun accountSwitchAndLogoutExcludeOldRefreshAndQueuedRequests() {
        val refreshing = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val disk = MemorySessionStorage()
        val repo = repository(disk) { _, _ ->
            refreshing.countDown()
            check(finish.await(5, TimeUnit.SECONDS))
            tokens('b', 's')
        }
        val first = tokens()
        repo.install(backend, "user-a", first) {}
        val old = repo.state.value.ref!!
        val caller = Executors.newSingleThreadExecutor()
        try {
            val task = caller.submit<String> { repo.accessToken(old, first.accessToken) }
            assertTrue(refreshing.await(5, TimeUnit.SECONDS))
            val issued = tokens('c', 't')
            repo.install(backend, "user-b", issued) {}
            val current = repo.state.value.ref!!
            finish.countDown()
            val stale = assertThrows(ExecutionException::class.java) { task.get(5, TimeUnit.SECONDS) }
            assertEquals("account_changed", (stale.cause as BackendAuthException).code)
            assertEquals("account_changed", assertThrows(BackendAuthException::class.java) { repo.accessToken(old) }.code)
            assertEquals(issued.accessToken, repo.accessToken(current))
            assertEquals(issued.refreshToken, disk.saved!!.refreshToken)
            repo.clear(current)
            assertNull(disk.saved)
            assertNull(repo.state.value.ref)
        } finally {
            finish.countDown()
            caller.shutdownNow()
        }
    }

    @Test
    fun invalidPersistenceAndBackendChangesRequireSignIn() {
        val disk = MemorySessionStorage().apply { failWrite = true }
        val repo = repository(disk)
        assertEquals("session_storage_unavailable", assertThrows(BackendAuthException::class.java) {
            repo.install(backend, "user-a", tokens()) {}
        }.code)
        assertNull(repo.state.value.ref)
        assertNull(disk.saved)
        disk.failWrite = false
        repo.install(backend, "user-a", tokens()) {}
        server = "https://another.example"
        repo.backendChanged()
        assertNull(disk.saved)
        assertEquals("backend_changed", repo.state.value.loginReason)
    }
}
