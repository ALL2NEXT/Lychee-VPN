package io.github.all2next.vpn.shared.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedTestStageScopeTest {
    @Test
    fun `all quality toggle combinations use the nearest enabled predecessor`() {
        for (mask in 0..7) {
            val settings = SpeedTestSettings.default().copy(
                tcpingEnabled = mask and 1 != 0,
                urlTestEnabled = mask and 2 != 0,
                bandwidthEnabled = mask and 4 != 0
            )
            assertEquals(SpeedTestStageScope.CurrentGroup,
                settings.inputScopeFor(SpeedTestStage.TCPING))
            assertEquals(
                if (settings.tcpingEnabled) SpeedTestStageScope.PreviousResult(SpeedTestStage.TCPING)
                else SpeedTestStageScope.CurrentGroup,
                settings.inputScopeFor(SpeedTestStage.URL_TEST)
            )
            assertEquals(
                when {
                    settings.urlTestEnabled -> SpeedTestStageScope.PreviousResult(SpeedTestStage.URL_TEST)
                    settings.tcpingEnabled -> SpeedTestStageScope.PreviousResult(SpeedTestStage.TCPING)
                    else -> SpeedTestStageScope.CurrentGroup
                },
                settings.inputScopeFor(SpeedTestStage.BANDWIDTH)
            )
            val finalQualityInput = when {
                settings.bandwidthEnabled -> SpeedTestStageScope.PreviousResult(SpeedTestStage.BANDWIDTH)
                settings.urlTestEnabled -> SpeedTestStageScope.PreviousResult(SpeedTestStage.URL_TEST)
                settings.tcpingEnabled -> SpeedTestStageScope.PreviousResult(SpeedTestStage.TCPING)
                else -> SpeedTestStageScope.CurrentGroup
            }
            assertEquals(finalQualityInput, settings.inputScopeFor(SpeedTestStage.IP_QUALITY))
        }
    }

    @Test
    fun `categories preserve the four stage execution order`() {
        assertEquals(listOf(1, 2, 3, 4), SpeedTestStage.entries.map { it.number })
        assertEquals(listOf(SpeedTestStage.TCPING, SpeedTestStage.URL_TEST, SpeedTestStage.BANDWIDTH),
            SpeedTestStage.entries.filter { it.category == SpeedTestCategory.LINK_QUALITY })
        assertEquals(listOf(SpeedTestStage.IP_QUALITY),
            SpeedTestStage.entries.filter { it.category == SpeedTestCategory.IP_QUALITY })
    }
}
