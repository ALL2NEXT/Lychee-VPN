package io.github.all2next.vpn.modules.subscription.data

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SubscriptionPreferencesTest {
    private val store = MemoryPreferences()
    private val preferences = SubscriptionPreferences(store)

    @Test
    fun subscriptionCacheIsIsolatedByScopeAndCanBeCleared() = runBlocking {
        store.updateData { preferences ->
            preferences.toMutablePreferences().apply {
                this[stringPreferencesKey("subscription_list_json")] = "legacy public list"
            }
        }
        assertNull(preferences.subscriptionListJson("account-a").first())
        preferences.setSubscriptionList("account A list", "account-a")
        assertEquals("account A list", preferences.subscriptionListJson("account-a").first())
        assertNull(preferences.subscriptionListJson("account-b").first())
        preferences.setSubscriptionList("account B list", "account-b")
        assertNull(preferences.subscriptionListJson("account-a").first())
        assertEquals("account B list", preferences.subscriptionListJson("account-b").first())
        preferences.clearSubscriptionList()
        assertNull(preferences.subscriptionListJson("account-b").first())
    }
}
