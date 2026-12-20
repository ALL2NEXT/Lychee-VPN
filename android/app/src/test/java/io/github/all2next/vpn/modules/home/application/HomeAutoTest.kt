package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeAutoTest {
    private val link = listOf(SpeedTestStage.URL_TEST, SpeedTestStage.TCPING)
    private val ip = listOf(SpeedTestStage.IP_QUALITY)
    private val displayed = link + ip

    @Test fun automaticLinkTestsRespectDisplayedStages() {
        val defaults = HomeModuleSettings.DEFAULT
        assertEquals(emptyList<SpeedTestStage>(), defaults.automaticStages(displayed, true))
        val enabled = defaults.copy(autoLinkTest = true)
        assertEquals(displayed, enabled.automaticStages(displayed, true))
        assertEquals(link, enabled.automaticStages(displayed, false))
    }
}
