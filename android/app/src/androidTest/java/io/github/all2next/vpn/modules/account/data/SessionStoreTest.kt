package io.github.all2next.vpn.modules.account.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionStoreTest {
    @Test
    fun encryptedNoBackupFileSurvivesStoreRecreationAndKeyLossRequiresLogin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alias = "session_test_${UUID.randomUUID()}"
        val store = SessionStore(context, alias)
        val path = File(context.noBackupFilesDir, alias)
        val backend = "https://backend.example"
        val refresh = "A".repeat(43)
        val expiry = System.currentTimeMillis() + 60_000L
        try {
            store.write(StoredSession(backend, "user-a", refresh, expiry, expiry))
            assertTrue(path.isFile)
            assertFalse(path.readBytes().decodeToString().contains(refresh))
            val restored = SessionStore(context, alias).read()!!
            assertEquals(refresh, restored.refreshToken)
            assertEquals(expiry, restored.refreshExpiresAt)

            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
            val repository = SessionRepository(SessionStore(context, alias), "user-a", { backend }, { false }, { 0L }) { _, _ ->
                error("refresh must not run with an invalid key")
            }
            assertEquals("session_storage_unavailable", repository.state.value.loginReason)
            assertNull(repository.state.value.ref)
            assertFalse(path.exists())
        } finally {
            store.clear()
        }
    }
}
