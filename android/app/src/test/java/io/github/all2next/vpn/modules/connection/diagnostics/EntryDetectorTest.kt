package io.github.all2next.vpn.modules.connection.diagnostics

import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryDetectorTest {
    private val settings = IpAddressTestSettings()

    @Test fun literalsSkipDns() = runBlocking {
        val v4 = EntryDetector.detect("104.16.0.1", settings) { error("无需解析") }
        val v6 = EntryDetector.detect("[2606:4700::1]", settings) { error("无需解析") }
        assertEquals("Cloudflare", v4.ipv4Results.single().cdnProvider)
        assertEquals("Cloudflare", v6.ipv6Results.single().cdnProvider)
    }

    @Test fun domainKeepsDistinctAddressesAndHonorsFamily() = runBlocking {
        val resolve = { host: String ->
            assertEquals("edge.example", host)
            val v4 = InetAddress.getByName("103.244.50.1")
            arrayOf(v4, v4, InetAddress.getByName("2001:db8::1"))
        }
        val all = EntryDetector.detect("edge.example", settings, resolve)
        assertEquals("Fastly", all.ipv4Results.single().cdnProvider)
        assertNull(all.ipv6Results.single().cdnProvider)
        assertEquals(true, all.ipv6Results.single().cdnRangesAvailable)
        val v6 = EntryDetector.detect("edge.example", settings.copy(ipv4Enabled = false), resolve)
        assertEquals(emptyList<Any>(), v6.ipv4Results)
        assertEquals(all.ipv6Results, v6.ipv6Results)
    }

    @Test fun missingAndInvalidServersHaveDistinctStates() = runBlocking {
        val missing = EntryDetector.detect("", settings) { error("无需解析") }
        val failed = EntryDetector.detect("bad.example", settings) { throw UnknownHostException() }
        assertEquals(IpAddressDetectionStatus.NOT_CHECKED, missing.status)
        assertEquals(IpAddressDetectionStatus.FAILED, failed.status)
    }
}
