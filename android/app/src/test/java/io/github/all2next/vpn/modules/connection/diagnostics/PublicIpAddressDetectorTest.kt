package io.github.all2next.vpn.modules.connection.diagnostics

import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PublicIpAddressDetectorTest {
    @Test fun dualStackQueriesOnce() = runBlocking {
        var calls = 0
        val result = probeAddresses(IpAddressTestSettings()) {
            calls++
            IpAddressProbeResult("ipwho.is", "2001:db8::1")
        }
        assertEquals(1, calls)
        assertEquals("2001:db8::1", result.ipv6Results.single().address)
    }

    @Test fun respectsEnabledFamilies() = runBlocking {
        val settings = IpAddressTestSettings(ipv6Enabled = false)
        val result = probeAddresses(settings) { IpAddressProbeResult("ipwho.is", "8.8.8.8") }
        assertEquals("8.8.8.8", result.ipv4Results.single().address)
        val filtered = probeAddresses(settings) { IpAddressProbeResult("ipwho.is", "2001:db8::1") }
        assertEquals(emptyList<IpAddressProbeResult>(), filtered.ipv6Results)
    }

    @Test fun parsesOnlySuccessfulIpWhoReplies() {
        assertEquals("8.8.8.8", probeAddressText("""{"success":true,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText("""{"success":false,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText("invalid"))
    }

    @Test fun distinguishesTimeoutFromFailure() = runBlocking {
        val settings = IpAddressTestSettings(ipv6Enabled = false)
        assertEquals(true, probeAddresses(settings) { null }.timedOut)
        assertEquals(false, probeAddresses(settings) { IpAddressProbeResult("ipwho.is", null) }.timedOut)
    }
}
