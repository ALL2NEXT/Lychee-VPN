package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SkinSettingsTest {
    @Test
    fun defaultAppearanceKeepsBlueGreyBaseColor() {
        val settings = SkinSettings()

        assertFalse(settings.liquidGlassEnabled)
        assertEquals(SkinThemeMode.LIGHT, settings.themeMode)
        assertEquals(0xFF37474FL, settings.baseColorArgb)
        assertEquals(SkinSettings.DEFAULT_BASE_COLOR_ARGB, settings.baseColorArgb)
    }

    @Test
    fun appearancePreservesCustomBaseColor() {
        val settings = SkinSettings(baseColorArgb = 0xFF123456L)

        assertEquals(SkinThemeMode.LIGHT, settings.themeMode)
        assertEquals(0xFF123456L, settings.baseColorArgb)
    }

    @Test
    fun installedDefaultsSelectHomeQualityTestCards() {
        val settings = SkinSettings()

        assertEquals(SpeedTestStage.entries, settings.homeTestDisplayStages)
    }
}
