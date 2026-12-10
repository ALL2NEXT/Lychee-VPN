package io.github.all2next.vpn.modules.settings.data

import android.app.Application
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.shared.model.SkinThemeMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SkinSettingsCodecTest {
    @Test
    fun legacyRefractionFlagDefaultsGlassOffAndIsRemovedWhenSettingsAreSaved() {
        val legacyKey = stringPreferencesKey("skin_settings_json")
        val legacyPreferences = preferencesOf(
            legacyKey to """{"baseColorArgb":4279383126,"themeMode":"dark","monetEnabled":false,"liquidGlassRefractionEnabled":true}"""
        )

        val decoded = SkinSettingsCodec.decodeSkinSettings(legacyPreferences)

        assertFalse(decoded.liquidGlassEnabled)
        assertFalse(decoded.monetEnabled)
        assertEquals(SkinThemeMode.DARK, decoded.themeMode)
        assertEquals(0xFF123456L, decoded.baseColorArgb)

        val savedJson = JSONObject(
            SkinSettingsCodec.encodeSkinSettings(decoded.copy(liquidGlassEnabled = true))
        )
        assertTrue(savedJson.getBoolean("liquidGlassEnabled"))
        assertFalse(savedJson.has("liquidGlassRefractionEnabled"))
        assertFalse(savedJson.getBoolean("monetEnabled"))
        assertEquals(0xFF123456L, savedJson.getLong("baseColorArgb"))
        assertEquals("dark", savedJson.getString("themeMode"))
    }
}
