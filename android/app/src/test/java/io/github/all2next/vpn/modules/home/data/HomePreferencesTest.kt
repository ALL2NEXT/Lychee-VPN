package io.github.all2next.vpn.modules.home.data

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import android.app.Application
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class HomePreferencesTest {
    @Test fun preservesLegacyPanelVisibilityWhenSavingAutoTest() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("ip_address_test_settings_json")
        store.edit {
            it[key] = """{"showOnHome":false,"ipv4Enabled":false,"timeoutSeconds":11}"""
        }
        val prefs = HomePreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(false, prefs.homeModuleSettings.first().showIpAddressTest)
        prefs.setAutoTest(link = false, enabled = true)
        val saved = prefs.homeModuleSettings.first()
        assertEquals(false, saved.showIpAddressTest)
        assertEquals(true, saved.autoIpTest)
    }
}
