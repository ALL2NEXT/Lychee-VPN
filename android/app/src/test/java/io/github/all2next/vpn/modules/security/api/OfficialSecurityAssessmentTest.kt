package io.github.all2next.vpn.modules.security.api

import org.junit.Assert.assertEquals
import org.junit.Test

class OfficialSecurityAssessmentTest {
    @Test
    fun cleanAssessmentHasNoCodes() {
        assertEquals(OfficialSecurityAssessment("clean", emptyList()), OfficialSecurityAssessment.fromFindings(emptyList()))
    }

    @Test
    fun flaggedAssessmentKeepsEveryDistinctFinding() {
        assertEquals(
            OfficialSecurityAssessment("flagged", listOf("frida_maps", "http_proxy_configured")),
            OfficialSecurityAssessment.fromFindings(listOf(" frida_maps ", "http_proxy_configured", "frida_maps"))
        )
    }
}
