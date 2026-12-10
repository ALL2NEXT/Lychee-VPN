package io.github.all2next.vpn.modules.settings.data

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SkinThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class AppPreferencesTest {
    @Test
    fun legacyNavigationStylesAreIgnoredAndRemovedWhenSettingsAreSaved() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val activeKey = stringPreferencesKey("skin_settings_json")

        listOf("classic", "native", "capsule").forEach { legacyStyle ->
            val store = MemoryPreferences()
            store.updateData {
                it.toMutablePreferences().apply {
                    this[activeKey] =
                        """{"navigationStyle":"$legacyStyle","monetEnabled":false,"themeMode":"dark"}"""
                }
            }

            val preferences = AppPreferences(context, store)
            assertFalse(preferences.skinSettings.first().monetEnabled)
            assertEquals(SkinThemeMode.DARK, preferences.skinSettings.first().themeMode)

            preferences.updateSkinSettings { it }

            val savedSettings = org.json.JSONObject(checkNotNull(store.data.first()[activeKey]))
            assertFalse(savedSettings.has("navigationStyle"))
        }
    }

    @Test
    fun appearanceIgnoresRemovedOptionsAndKeepsOtherStoredData() = runBlocking {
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
                this[activeKey] = """{"monetEnabled":false,"baseColorArgb":4279383126,"appIconPresetId":"shield","homeIconEffect":"radial_particle","homeIconEffectEnabled":true,"homeConnectedParticleEffectEnabled":true,"homeDisconnectedIconEffect":"rotate","homeConnectingIconEffect":"rotate","homeDisconnectingIconEffect":"breathe","homeConnectedIconEffect":"blink","homeDisconnectedImagePath":"/old/disconnected.png","homeConnectingImagePath":"/old/connecting.png","homeDisconnectingImagePath":"/old/disconnecting.png","homeConnectedImagePath":"/old/connected.png"}"""
            }
        }
        assertEquals(false, preferences.skinSettings.first().monetEnabled)
        preferences.updateSkinSettings { it.copy(themeMode = SkinThemeMode.DARK) }
        val reloaded = AppPreferences(context, store).skinSettings.first()
        assertEquals(false, reloaded.monetEnabled)
        assertEquals(0xFF123456L, reloaded.baseColorArgb)
        assertEquals(SkinThemeMode.DARK, reloaded.themeMode)
        val savedSkinSettings = org.json.JSONObject(checkNotNull(store.data.first()[activeKey]))
        assertFalse(savedSkinSettings.has("appIconPresetId"))
        assertFalse(savedSkinSettings.has("homeIconEffect"))
        assertFalse(savedSkinSettings.has("homeIconEffectEnabled"))
        assertFalse(savedSkinSettings.has("homeConnectedParticleEffectEnabled"))
        assertFalse(savedSkinSettings.has("homeDisconnectedIconEffect"))
        assertFalse(savedSkinSettings.has("homeConnectingIconEffect"))
        assertFalse(savedSkinSettings.has("homeDisconnectingIconEffect"))
        assertFalse(savedSkinSettings.has("homeConnectedIconEffect"))
        assertFalse(savedSkinSettings.has("homeDisconnectedImagePath"))
        assertFalse(savedSkinSettings.has("homeConnectingImagePath"))
        assertFalse(savedSkinSettings.has("homeDisconnectingImagePath"))
        assertFalse(savedSkinSettings.has("homeConnectedImagePath"))
        assertEquals("""[{"monetEnabled":false}]""", store.data.first()[obsoleteKey])
    }
}
