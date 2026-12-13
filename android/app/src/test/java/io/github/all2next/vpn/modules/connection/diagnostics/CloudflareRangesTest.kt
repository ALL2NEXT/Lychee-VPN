package io.github.all2next.vpn.modules.connection.diagnostics

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudflareRangesTest {
    private fun match(ip: String) = CloudflareRanges.contains(InetAddress.getByName(ip).address)

    @Test fun ipv4Boundaries() {
        assertEquals(false, match("173.245.47.255"))
        assertEquals(true, match("173.245.48.0"))
        assertEquals(true, match("173.245.63.255"))
        assertEquals(false, match("173.245.64.0"))
    }

    @Test fun ipv6Boundaries() {
        assertEquals(true, match("2606:4700::1"))
        assertEquals(true, match("2a06:98c7:ffff::1"))
        assertEquals(false, match("2a06:98c8::1"))
        assertEquals(false, match("2001:db8::1"))
    }
}
