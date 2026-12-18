package io.github.all2next.vpn.modules.home.data

import org.junit.Assert.*
import org.junit.Test

class IpLarkLookupTest {
    @Test fun mapsWebFieldsToHomeMetadata() {
        val fields = mapOf("国家/地区" to "美国", "ASN" to "AS36352 HostPapa (https://example.org)", "IP评分" to "72/100")
        assertEquals(IpMetadata("US", 36352L, "HostPapa", fields), ipLarkMetadata(fields))
        assertNull(ipLarkMetadata(emptyMap()))
    }

    @Test fun keepsDisplayedValuesAndOmitsMissingFields() {
        val (ip, fields) = requireNotNull(parseIpLarkCard(
            """{"ip":"198.84.118.47","fields":{"数字地址":"3327****047","IP评分":"72/100"}}"""
        ))
        assertEquals("198.84.118.47", ip)
        assertEquals("3327****047", fields["数字地址"])
        assertEquals("72/100", fields["IP评分"])
        assertNull(fields["代理检测"])
    }

    @Test fun ignoresIncompletePages() {
        listOf("null", "{}", "403 Forbidden").forEach { assertNull(parseIpLarkCard(it)) }
    }
}
