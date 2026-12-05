package io.github.all2next.vpn.core.network.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BackendSessionsTest {
    private class MemoryStorage : SessionStorage {
        @Volatile private var bytes: ByteArray? = null
        override fun read() = bytes?.copyOf()
        override fun write(plaintext: ByteArray?) { bytes = plaintext?.copyOf() }
    }

    private val backend = "https://worker.example"
    private val id = "1858a762-c834-47eb-83ce-89daa87f98f3"
    private val clock = Instant.parse("2026-12-05T00:00:00Z")
    private fun token(value: Int) = ByteArray(32) { value.toByte() }.base64Url()

    private fun tokens(offset: Int, accessInSeconds: Long) = BackendTokens(
        tokenType = "DPoP",
        sessionId = id,
        accessToken = token(offset),
        refreshToken = token(offset + 1),
        accessExpiresAt = clock.plusSeconds(accessInSeconds).toString(),
        refreshExpiresAt = clock.plusSeconds(3_600).toString(),
        absoluteExpiresAt = clock.plusSeconds(86_400).toString()
    )

    @Test
    fun expiredAccessIsRefreshedOnceAcrossConcurrentRequests() {
        val storage = MemoryStorage()
        val sessions = BackendSessions(storage, clock::toEpochMilli)
        sessions.install(backend, "user", tokens(1, -1))
        val issued = AtomicInteger()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(8)
        try {
            val requests = (1..8).map {
                executor.submit<String> {
                    start.await()
                    sessions.access(backend, BackendSessionOwner("user", id)) { previous ->
                        assertEquals(token(2), previous.refreshToken)
                        assertNull(storage.read())
                        issued.incrementAndGet()
                        tokens(3, 900)
                    }.accessToken
                }
            }
            start.countDown()
            assertEquals(List(8) { token(3) }, requests.map { it.get(5, TimeUnit.SECONDS) })
            assertEquals(1, issued.get())
            assertEquals(token(3), BackendSessions(storage, clock::toEpochMilli).access(backend, null) {
                error("restored session should still be valid")
            }.accessToken)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun ambiguousRefreshFailureCannotReuseTheSpentCredentialEvenAfterRestart() {
        val storage = MemoryStorage()
        val sessions = BackendSessions(storage, clock::toEpochMilli)
        sessions.install(backend, "user", tokens(1, -1))
        assertThrows(IOException::class.java) {
            sessions.access(backend, null) {
                assertNull(storage.read())
                throw IOException("connection closed after upload")
            }
        }
        assertNull(sessions.identity.value)
        assertNull(BackendSessions(storage, clock::toEpochMilli).identity.value)
        assertThrows(IOException::class.java) {
            sessions.access(backend, null) { error("a spent token cannot be sent") }
        }
    }

    @Test
    fun staleUnauthorizedRequestsUseTheNewTokenOnlyWithinTheSameSessionAndBackend() {
        val sessions = BackendSessions(MemoryStorage(), clock::toEpochMilli)
        sessions.install(backend, "user", tokens(1, 900))
        val rejected = sessions.access(backend, null) { error("still fresh") }
        val renewed = sessions.access(backend, null, rejected) { tokens(3, 900) }
        assertEquals(renewed.accessToken, sessions.access(backend, null, rejected) {
            error("a concurrent request already refreshed")
        }.accessToken)
        assertThrows(IOException::class.java) {
            sessions.access("https://other.example", null) { error("cannot use a different backend") }
        }
        assertThrows(IOException::class.java) {
            sessions.access(backend, BackendSessionOwner("another-user")) { error("cannot change request owner") }
        }
    }
}
