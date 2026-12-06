package io.github.all2next.vpn.modules.account.data

import android.content.Context
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountDevicesState
import io.github.all2next.vpn.modules.account.api.AccountInfo
import java.lang.reflect.InvocationTargetException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.flow.MutableStateFlow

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

        assertNull(AccountManager(context, MemorySessionStorage()).currentAccount())
        assertFalse(preferences.contains("account_id"))
        assertFalse(preferences.contains("traffic_total_total_bytes"))
        assertEquals("existing-install", preferences.getString("install_id", null))
        assertEquals(true, preferences.getBoolean("offline_mode_enabled", false))
    }

    @Test
    fun legacyGuestResponseCannotCreateAnAuthenticatedSession() {
        val manager = AccountManager(context, MemorySessionStorage())
        val persist = AccountManager::class.java.getDeclaredMethod("persistAccount", AccountInfo::class.java)
        persist.isAccessible = true

        for (email in listOf("", "user@example.com")) {
            val error = assertThrows(InvocationTargetException::class.java) {
                persist.invoke(manager, AccountInfo(uid = "legacy-uid", accountType = "guest", email = email))
            }
            assertEquals("account_not_registered", error.cause?.message)
        }
        assertNull(manager.currentAccount())
        assertFalse(preferences.contains("account_id"))
    }

    @Test
    fun savedProfileRequiresMatchingCredentialsAfterRestart() {
        preferences.edit()
            .putString("account_id", "registered-uid")
            .putString("account_type", "formal")
            .putString("account_email", "user@example.com")
            .commit()

        assertNull(AccountManager(context, MemorySessionStorage()).currentAccount())
        assertEquals("registered-uid", preferences.getString("account_id", null))
        val expiry = System.currentTimeMillis() + 60_000L
        val stored = StoredSession(AppConfig.BACKEND_URL, "registered-uid", "r".repeat(43), expiry, expiry)
        val restored = AccountManager(context, MemorySessionStorage(stored))
        assertEquals("registered-uid", restored.currentAccount()?.uid)
        assertEquals("registered-uid", restored.requestSession()?.uid)
    }

    @Test
    fun deviceListCacheIsClearedForOfflineModeAndAccountChanges() {
        preferences.edit()
            .putString("account_id", "first-uid")
            .putString("account_type", "formal")
            .putString("account_email", "first@example.com")
            .commit()
        val manager = AccountManager(context, MemorySessionStorage())
        val cached = AccountDevicesState(
            accountUid = "first-uid",
            devices = listOf(AccountDeviceInfo(id = 7L, brand = "Test", model = "Phone")),
            isLoaded = true
        )
        setCachedDevices(manager, cached)

        manager.setOfflineMode(true)
        assertEquals(AccountDevicesState(), manager.accountDevices.value)

        manager.setOfflineMode(false)
        setCachedDevices(manager, cached)
        val persist = AccountManager::class.java.getDeclaredMethod("persistAccount", AccountInfo::class.java)
        persist.isAccessible = true
        persist.invoke(manager, AccountInfo(uid = "second-uid", email = "second@example.com"))

        assertEquals(AccountDevicesState(), manager.accountDevices.value)
    }

    private fun setCachedDevices(manager: AccountManager, state: AccountDevicesState) {
        val field = AccountManager::class.java.getDeclaredField("_accountDevices")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(manager) as MutableStateFlow<AccountDevicesState>).value = state
    }
}
