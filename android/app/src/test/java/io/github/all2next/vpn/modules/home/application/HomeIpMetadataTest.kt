package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.home.data.IpMetadata
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class HomeIpMetadataTest {
    @Test fun originalEntryAndExitUseOneRemoteLookupPerAddress() = runBlocking {
        fun snapshot(ip: String) = IpAddressSnapshot(ipv4Results = listOf(IpAddressProbeResult("test", ip)))
        val output = MutableStateFlow(emptyMap<String, IpMetadata>())
        val calls = mutableListOf<String>()
        val task = launch {
            collectHomeMetadata(
                flowOf(IpAddressDetectionState(snapshot("1.1.1.1"), snapshot("8.8.8.8"))),
                flowOf(snapshot("1.1.1.1")), flowOf(IpAddressTestSettings()),
                { calls.add(it); IpMetadata("JP", 123L, "Remote") }, output
            )
        }
        val results = withTimeout(5000) { output.first { it.size == 2 } }
        assertEquals("Remote", results["1.1.1.1"]?.organization)
        assertEquals("JP", results["8.8.8.8"]?.country)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), calls.sorted())
        task.cancelAndJoin()
    }

    @Test fun deduplicatesAndCancelsRemovedAddresses() = runBlocking {
        fun snapshot(ip: String) = IpAddressSnapshot(ipv4Results = listOf(IpAddressProbeResult("test", ip)))
        val original = snapshot("1.1.1.1")
        val state = MutableStateFlow(IpAddressDetectionState(original, snapshot("8.8.8.8")))
        val entry = MutableStateFlow(snapshot("1.1.1.1"))
        val output = MutableStateFlow(emptyMap<String, IpMetadata>())
        val calls = mutableListOf<String>()
        val stopped = mutableSetOf<String>()
        val lookup: suspend (String) -> IpMetadata = { address ->
            calls.add(address)
            if (address == "8.8.8.8") {
                try { awaitCancellation() } finally { stopped.add(address) }
            }
            IpMetadata(null, null, null)
        }
        val settings = MutableStateFlow(IpAddressTestSettings())
        val task = launch { collectHomeMetadata(state, entry, settings, lookup, output) }
        withTimeout(5000) {
            output.first { it.size == 1 }
            entry.value = snapshot("8.8.4.4")
            output.first { it.size == 2 }
            state.value = IpAddressDetectionState(original, snapshot("1.1.1.1"))
            output.first { it.keys == setOf("1.1.1.1", "8.8.4.4") }
        }
        withTimeout(5000) { while ("8.8.8.8" !in stopped) kotlinx.coroutines.yield() }
        assertEquals(listOf("1.1.1.1", "8.8.8.8", "8.8.4.4"), calls)
        val disabled = IpLookupSettings(region = false, asn = false)
        withTimeout(5000) {
            settings.value = settings.value.copy(entry = disabled)
            output.first { it.keys == setOf("1.1.1.1") }
            settings.value = settings.value.copy(exit = disabled)
            output.first { it.isEmpty() }
        }
        task.cancelAndJoin()
    }
}
