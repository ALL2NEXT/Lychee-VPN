package io.github.all2next.vpn.modules.settings.data

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.SkinSettings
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
class AppPreferencesTest {
    @Test
    fun appearanceReadsTheSameStoredFieldsAndKeepsLegacyData() = runBlocking {
        val store = MemoryPreferences()
        val obsoleteKey = stringPreferencesKey("skin_schemes_json")
        val activeKey = stringPreferencesKey("skin_settings_json")
        store.updateData {
            it.toMutablePreferences().apply {
                this[obsoleteKey] = """[{"monetEnabled":false}]"""
            }
        }
        val context = RuntimeEnvironment.getApplication()
        val preferences = AppPreferences(context, store)
        assertEquals(SkinSettings(), preferences.skinSettings.first())

        store.updateData {
            it.toMutablePreferences().apply {
                this[activeKey] = """{"monetEnabled":false,"appIconPresetId":"shield"}"""
            }
        }
        assertEquals(false, preferences.skinSettings.first().monetEnabled)
        preferences.updateSkinSettings { it.copy(homeIconEffectEnabled = true) }
        val reloaded = AppPreferences(context, store).skinSettings.first()
        assertEquals(false, reloaded.monetEnabled)
        assertEquals("shield", reloaded.appIconPresetId)
        assertEquals(true, reloaded.homeIconEffectEnabled)
        assertEquals("""[{"monetEnabled":false}]""", store.data.first()[obsoleteKey])
    }
}
