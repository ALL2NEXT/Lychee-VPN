package io.github.all2next.vpn.modules.connection.diagnostics

import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PublicIpAddressDetectorTest {
    @Test fun probesStopAtFirstAddressAndKeepTimeoutStatus() = runBlocking {
        val sources = IpAddressProbeSource.entries.reversed()
        val calls = mutableListOf<IpAddressProbeSource>()
        val result = firstAddress(sources) { source ->
            calls.add(source)
            if (calls.size == 1) null else IpAddressProbeResult(source.displayName, "1.1.1.1")
        }
        assertEquals(sources.take(2), calls)
        assertEquals("1.1.1.1", result.first?.address)
        assertEquals(false, result.second)
        assertEquals(null to true, firstAddress(sources) { null })
        assertEquals(null to false, firstAddress(sources) { IpAddressProbeResult(it.displayName, null) })
    }
}
