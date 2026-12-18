package io.github.all2next.vpn.modules.home.ui

import org.junit.Assert.*
import org.junit.Test

class IpLarkDetailsTest {
    @Test fun matchesOnlyTheRequestedAddress() {
        assertFalse(matchesIpLarkAddress("198.84.118.47", "198.84.118.48"))
        assertTrue(matchesIpLarkAddress("2001:db8:0:0:0:0:0:1", "2001:DB8::1"))
        assertFalse(matchesIpLarkAddress("2001:db8:0:0:0:0:0:1", "example.com"))
    }

    @Test fun keepsDisplayedValuesAndOmitsMissingFields() {
        val (ip, fields) = requireNotNull(parseIpLarkCard(
            """{"ip":"198.84.118.47","fields":{"数字地址":"3327****047","IP评分":"72/100"}}"""
        ))
        assertTrue(matchesIpLarkAddress("198.84.118.47", ip))
        assertEquals("3327****047", fields["数字地址"])
        assertEquals("72/100", fields["IP评分"])
        assertNull(fields["代理检测"])
    }

    @Test fun ignoresIncompletePages() {
        listOf("null", "{}", "403 Forbidden").forEach { assertNull(parseIpLarkCard(it)) }
    }
}
