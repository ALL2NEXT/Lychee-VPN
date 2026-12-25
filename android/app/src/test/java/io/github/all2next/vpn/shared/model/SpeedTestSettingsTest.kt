package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedTestSettingsTest {
    @Test
    fun `default settings preserve test parameters`() {
        val settings = SpeedTestSettings.default()

        assertEquals(2_000L, settings.tcpingTimeoutMs)
        assertEquals(64, settings.tcpingConcurrency)
        assertEquals(5_000L, settings.urlTestTimeoutMs)
        assertEquals(16, settings.urlTestConcurrency)
        assertEquals(UrlTestTargets.DEFAULT_URL, settings.urlTestUrl)
        assertEquals(1, settings.bandwidthTestConcurrency)
        assertEquals(5_000L, settings.bandwidthTestDurationMs)
        assertEquals(3, settings.unlockTestConcurrency)
        assertEquals(4, settings.unlockTestRequestConcurrency)
        assertEquals(SpeedTestSettings(), settings)
    }

}
