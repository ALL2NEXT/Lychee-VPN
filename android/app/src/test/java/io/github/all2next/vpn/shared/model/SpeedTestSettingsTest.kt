package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestSettingsTest {
    @Test
    fun `default settings uses current group tcping and 204 defaults`() {
        val settings = SpeedTestSettings.default()

        assertEquals(SpeedTestStageScope.CurrentGroup, settings.inputScopeFor(SpeedTestStage.TCPING))
        assertTrue(settings.tcpingEnabled)
        assertEquals(SpeedTestSelectionMode.COUNT, settings.tcpingSelectionMode)
        assertEquals(10, settings.tcpingSelectionValue)
        assertEquals(2_000L, settings.tcpingTimeoutMs)
        assertEquals(64, settings.tcpingConcurrency)
        assertTrue(settings.urlTestEnabled)
        assertEquals(SpeedTestSelectionMode.COUNT, settings.urlTestSelectionMode)
        assertEquals(10, settings.urlTestSelectionValue)
        assertEquals(4_000L, settings.urlTestWarmupTimeoutMs)
        assertEquals(2_000L, settings.urlTestMeasurementTimeoutMs)
        assertEquals(16, settings.urlTestConcurrency)
        assertEquals(UrlTestTargets.DEFAULT_URL, settings.urlTestUrl)
        assertEquals(UrlTestTargets.DEFAULT_BACKUP_URL, settings.urlTestBackupUrl)
        assertFalse(settings.bandwidthEnabled)
        assertEquals(1, settings.bandwidthTestConcurrency)
        assertEquals(5_000L, settings.bandwidthTestDurationMs)
        assertEquals(3, settings.unlockTestConcurrency)
        assertEquals(4, settings.unlockTestRequestConcurrency)
        assertEquals(100, SpeedTestSettings().tcpingSelectionValue)
        assertEquals(50, SpeedTestSettings().urlTestSelectionValue)
        assertEquals(50, settings.bandwidthSelectionValue)
    }
}
