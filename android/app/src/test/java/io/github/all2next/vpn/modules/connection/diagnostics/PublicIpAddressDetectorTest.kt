package io.github.all2next.vpn.modules.connection.diagnostics

import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class PublicIpAddressDetectorTest {
    @Test fun originalUsesOnlyIpWhoOnce() = runBlocking {
        val calls = mutableListOf<IpAddressProbeSource>()
        val result = probeAddresses(IpAddressTestSettings(), isExit = false) { source, _ ->
            calls.add(source)
            IpAddressProbeResult(source.displayName, "2001:db8::1")
        }
        assertEquals(listOf(IpAddressProbeSource.IPWHOIS), calls)
        assertEquals("2001:db8::1", result.ipv6Results.single().address)
    }

    @Test fun exitUsesOnlyLarkForBothFamiliesConcurrently() = runBlocking {
        val started = mutableSetOf<Boolean>()
        val ready = CompletableDeferred<Unit>()
        val result = withTimeout(3000) {
            probeAddresses(IpAddressTestSettings(), isExit = true) { source, ipv6 ->
                assertEquals(IpAddressProbeSource.IPLARK, source)
                started.add(ipv6)
                if (started.size == 2) ready.complete(Unit)
                ready.await()
                if (ipv6) null else IpAddressProbeResult(source.displayName, "8.8.8.8")
            }
        }
        assertEquals("8.8.8.8", result.ipv4Results.single().address)
        assertEquals(false, result.timedOut)
    }

    @Test fun parsesOnlySuccessfulIpWhoReplies() {
        val who = IpAddressProbeSource.IPWHOIS
        assertEquals("8.8.8.8", probeAddressText(who, """{"success":true,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText(who, """{"success":false,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText(who, "invalid"))
    }

    @Test fun distinguishesTimeoutFromFailure() = runBlocking {
        val settings = IpAddressTestSettings(ipv6Enabled = false)
        assertEquals(true, probeAddresses(settings, isExit = false) { _, _ -> null }.timedOut)
        assertEquals(false, probeAddresses(settings, isExit = false) { source, _ -> IpAddressProbeResult(source.displayName, null) }.timedOut)
    }
}
