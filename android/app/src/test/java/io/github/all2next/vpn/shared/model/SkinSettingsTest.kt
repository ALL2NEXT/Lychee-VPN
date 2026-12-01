package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinSettingsTest {
    @Test
    fun defaultAppearanceEnablesMonetWithBlueGreyFallback() {
        val settings = SkinSettings()

        assertTrue(settings.monetEnabled)
        assertFalse(settings.homeIconEffectEnabled)
        assertEquals(SkinThemeMode.LIGHT, settings.themeMode)
        assertEquals(0xFF37474FL, settings.baseColorArgb)
        assertEquals(SkinSettings.DEFAULT_BASE_COLOR_ARGB, settings.baseColorArgb)
    }

    @Test
    fun appearanceCanUseTheCustomBaseColorWithMonetDisabled() {
        val settings = SkinSettings(monetEnabled = false, baseColorArgb = 0xFF123456L)

        assertFalse(settings.monetEnabled)
        assertEquals(SkinThemeMode.LIGHT, settings.themeMode)
        assertEquals(0xFF123456L, settings.baseColorArgb)
    }

    @Test
    fun installedDefaultsSelectTheAndroidLauncherAndQualityTestCards() {
        val settings = SkinSettings()

        assertEquals("android", settings.appIconPresetId)
        assertEquals(HomeNavigationStyle.CLASSIC, settings.navigationStyle)
        assertEquals(listOf(SpeedTestStage.TCPING, SpeedTestStage.URL_TEST, SpeedTestStage.BANDWIDTH),
            settings.homeTestDisplayStages)
    }
}
