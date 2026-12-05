package io.github.all2next.vpn.modules.account.data

import android.content.Context
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.network.auth.BackendSessions
import io.github.all2next.vpn.core.network.auth.BackendTokens
import io.github.all2next.vpn.core.network.auth.SessionStorage
import io.github.all2next.vpn.core.network.auth.base64Url
import java.time.Instant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AccountManagerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("account_identity", Context.MODE_PRIVATE)

    @Before
    @After
    fun clearPreferences() {
        preferences.edit().clear().commit()
    }

    @Test
    fun legacyGuestSessionIsClearedWithoutChangingDeviceOrOfflineSettings() {
        preferences.edit()
            .putString("account_id", "legacy-uid")
            .putString("account_type", "guest")
            .putString("account_email", "")
            .putLong("traffic_total_total_bytes", 123L)
            .putString("install_id", "existing-install")
            .putBoolean("offline_mode_enabled", true)
            .commit()

        assertNull(AccountManager(context).currentAccount())
        assertFalse(preferences.contains("account_id"))
        assertFalse(preferences.contains("traffic_total_total_bytes"))
        assertEquals("existing-install", preferences.getString("install_id", null))
        assertEquals(true, preferences.getBoolean("offline_mode_enabled", false))
    }

    @Test
    fun legacyRegisteredProfileRequiresPasswordLoginToCreateADeviceBoundSession() {
        storeCachedAccount()
        assertNull(AccountManager(context).currentAccount())
        assertEquals("registered-uid", preferences.getString("account_id", null))
    }

    @Test
    fun cachedProfileIsAvailableOnlyForTheMatchingSessionOwnerAndBackend() {
        storeCachedAccount()
        val sessions = BackendSessions(object : SessionStorage {
            private var bytes: ByteArray? = null
            override fun read() = bytes?.copyOf()
            override fun write(plaintext: ByteArray?) { bytes = plaintext?.copyOf() }
        })
        val now = Instant.now()
        val tokens = BackendTokens(
            "DPoP", "1858a762-c834-47eb-83ce-89daa87f98f3", ByteArray(32) { 1 }.base64Url(),
            ByteArray(32) { 2 }.base64Url(), now.plusSeconds(800).toString(),
            now.plusSeconds(1000).toString(), now.plusSeconds(2000).toString()
        )
        val backend = NetworkClient.backendScope()
        sessions.install(backend, "different-uid", tokens)
        assertNull(AccountManager(context, sessions).currentAccount())
        sessions.install("https://different.example", "registered-uid", tokens)
        assertNull(AccountManager(context, sessions).currentAccount())
        sessions.install(backend, "registered-uid", tokens)
        assertEquals("registered-uid", AccountManager(context, sessions).currentAccount()?.uid)
    }

    private fun storeCachedAccount() {
        preferences.edit()
            .putString("account_id", "registered-uid")
            .putString("account_type", "formal")
            .putString("account_email", "user@example.com")
            .commit()

    }
}
