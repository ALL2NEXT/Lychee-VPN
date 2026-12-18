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
    @Test fun allSourcesRunConcurrentlyAndKeepDistinctAddresses() = runBlocking {
        val started = mutableSetOf<Pair<IpAddressProbeSource, Boolean>>()
        val ready = CompletableDeferred<Unit>()
        val result = withTimeout(3000) {
            probeAddresses(IpAddressTestSettings()) { source, ipv6 ->
                started.add(source to ipv6)
                if (started.size == 3) ready.complete(Unit)
                ready.await()
                when {
                    ipv6 || source == IpAddressProbeSource.IPWHOIS -> IpAddressProbeResult(source.displayName,
                        if (source == IpAddressProbeSource.IPWHOIS) "2001:db8::1" else "2001:db8:0:0:0:0:0:1",
                        "2001:db8:0:0:0:0:0:1")
                    source == IpAddressProbeSource.IPLARK -> IpAddressProbeResult(source.displayName, "8.8.8.8")
                    else -> IpAddressProbeResult(source.displayName, "1.1.1.1")
                }
            }
        }
        assertEquals(3, started.size)
        assertEquals(setOf("8.8.8.8"), result.ipv4Results.map { it.address }.toSet())
        assertEquals(2, result.ipv6Results.single().source.split("、").size)
    }

    @Test fun parsesOnlySuccessfulIpWhoReplies() {
        val who = IpAddressProbeSource.IPWHOIS
        assertEquals("8.8.8.8", probeAddressText(who, """{"success":true,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText(who, """{"success":false,"ip":"8.8.8.8"}"""))
        assertEquals(null, probeAddressText(who, "invalid"))
    }

    @Test fun disabledSourcesAreSkippedAndTimeoutDoesNotHideSuccess() = runBlocking {
        val settings = IpAddressTestSettings(ipv6Enabled = false)
        val result = probeAddresses(settings) { source, ipv6 ->
            check(!ipv6 && source in settings.enabledProbeSources)
            if (source == IpAddressProbeSource.IPWHOIS) null else IpAddressProbeResult(source.displayName, "1.1.1.1")
        }
        assertEquals("1.1.1.1", result.ipv4Results.single().address)
        assertEquals(false, result.timedOut)
        assertEquals(true, probeAddresses(settings) { _, _ -> null }.timedOut)
        assertEquals(false, probeAddresses(settings) { source, _ -> IpAddressProbeResult(source.displayName, null) }.timedOut)
        probeAddresses(settings.copy(ipWhoIsEnabled = false, ipLarkEnabled = false)) { _, _ -> error("disabled") }
        Unit
    }
}
