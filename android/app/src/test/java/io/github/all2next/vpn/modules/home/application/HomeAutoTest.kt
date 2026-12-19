package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeAutoTest {
    private val link = listOf(SpeedTestStage.URL_TEST, SpeedTestStage.TCPING)
    private val ip = listOf(SpeedTestStage.IP_QUALITY)
    private val displayed = link + ip

    @Test fun independentSwitchesRespectDisplayedStages() {
        val defaults = HomeModuleSettings.DEFAULT
        assertEquals(emptyList<SpeedTestStage>(), defaults.automaticStages(displayed, true))
        assertEquals(displayed, defaults.copy(autoLinkTest = true).automaticStages(displayed, true))
        assertEquals(emptyList<SpeedTestStage>(), defaults.copy(autoIpTest = true).automaticStages(displayed, true))
        val both = defaults.copy(autoLinkTest = true, autoIpTest = true)
        assertEquals(displayed, both.automaticStages(displayed, true))
        assertEquals(link, both.automaticStages(displayed, false))
    }
}
