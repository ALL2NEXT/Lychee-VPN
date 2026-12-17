package io.github.all2next.vpn.modules.connection.diagnostics

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class CdnRangesTest {
    private fun match(ip: String) = CdnRanges.result("probe", ip, InetAddress.getByName(ip).address).cdnProvider

    @Test fun disabledMatchingKeepsOnlyTheAddress() {
        val ip = "173.245.48.0"
        val result = CdnRanges.result("probe", ip, InetAddress.getByName(ip).address, enabled = false)
        assertEquals(ip, result.normalizedAddress)
        assertEquals(null, result.cdnProvider)
        assertEquals(false, result.cdnRangesAvailable)
    }

    @Test fun ipv4Boundaries() {
        assertEquals(null, match("173.245.47.255"))
        assertEquals("Cloudflare", match("173.245.48.0"))
        assertEquals("Cloudflare", match("173.245.63.255"))
        assertEquals(null, match("173.245.64.0"))
    }

    @Test fun ipv6Boundaries() {
        assertEquals("Cloudflare", match("2606:4700::1"))
        assertEquals("Cloudflare", match("2a06:98c7:ffff::1"))
        assertEquals(null, match("2a06:98c8::1"))
        assertEquals(null, match("2001:db8::1"))
    }

    @Test fun matchesProvidersAcrossAddressFamilies() {
        assertEquals("Fastly", match("103.244.50.1"))
        assertEquals("Fastly", match("2a04:4e42::1"))
        assertEquals("Amazon CloudFront", match("108.138.0.1"))
        assertEquals("腾讯云", match("112.29.152.1"))
    }
}
