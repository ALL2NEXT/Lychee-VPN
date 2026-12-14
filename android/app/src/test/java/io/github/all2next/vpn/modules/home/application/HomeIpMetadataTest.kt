package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class HomeIpMetadataTest {
    @Test fun deduplicatesAndCancelsRemovedAddresses() = runBlocking {
        fun snapshot(ip: String) = IpAddressSnapshot(ipv4Results = listOf(IpAddressProbeResult("test", ip)))
        val original = snapshot("1.1.1.1")
        val state = MutableStateFlow(IpAddressDetectionState(original, snapshot("8.8.8.8")))
        val entry = MutableStateFlow(snapshot("1.1.1.1"))
        val output = MutableStateFlow(emptyMap<String, IpMetadata>())
        val calls = mutableListOf<Pair<String, Boolean>>()
        val stopped = mutableSetOf<String>()
        val lookup = object : IpLocationLookup {
            override val lookupRules = flowOf(RegionLookupMethod.defaultRules)
            override fun metadata(address: String, cdnProvider: String?, methods: List<RegionLookupMethod>,
                                  allowRemote: Boolean) = flow {
                calls.add(address to allowRemote)
                emit(IpMetadata("9.9.9.9"))
                emit(IpMetadata(address))
                try { awaitCancellation() } finally { stopped.add(address) }
            }
        }
        val task = launch { collectHomeMetadata(state, entry, lookup, output) }
        withTimeout(5000) {
            output.first { it.size == 2 }
            entry.value = snapshot("8.8.4.4")
            output.first { it.size == 3 }
            state.value = IpAddressDetectionState(original, snapshot("1.1.1.1"))
            output.first { it.keys == setOf("1.1.1.1", "8.8.4.4") }
        }
        assertEquals(setOf("8.8.8.8"), stopped)
        assertEquals(listOf("1.1.1.1" to false, "8.8.8.8" to true, "8.8.4.4" to true), calls)
        task.cancelAndJoin()
    }
}
