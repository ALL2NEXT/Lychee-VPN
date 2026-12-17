package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.shared.model.RegionSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.IpMetadata
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class HomeIpMetadataTest {
    @Test fun sameAddressKeepsSeparateRouteNamesAndProtectsOriginal() = runBlocking {
        val ip = "1.1.1.1"
        val snapshot = IpAddressSnapshot(ipv4Results = listOf(IpAddressProbeResult("test", ip)))
        val fields = IpLookupSettings(regionSources = RegionSource.entries.toSet())
        val settings = IpAddressTestSettings(entry = fields, exit = fields)
        val output = MutableStateFlow(emptyMap<MetadataKey, IpMetadata>())
        val lookup = object : IpLocationLookup {
            override fun metadata(
                address: String, cdnProvider: String?, allowRemote: Boolean,
                fields: IpLookupSettings, nameCountry: () -> String?
            ): Flow<IpMetadata> {
                assertFalse(allowRemote)
                return flowOf(IpMetadata(address, countryCode = nameCountry()))
            }
        }
        val task = launch {
            collectHomeMetadata(
                flowOf(IpAddressDetectionState(snapshot, snapshot)), flowOf(snapshot), flowOf(settings),
                flowOf("香港 → 日本"), lookup, output
            )
        }
        val results = withTimeout(5000) { output.first { it.size == 3 } }
        assertEquals("HK", results.getValue(fields.metadataKey(ip, true)).countryCode)
        assertEquals("JP", results.getValue(fields.metadataKey(ip, false)).countryCode)
        assertNull(results.getValue(fields.originalFields().metadataKey(ip, false)).countryCode)
        task.cancelAndJoin()
    }

    @Test fun deduplicatesAndCancelsRemovedAddresses() = runBlocking {
        fun snapshot(ip: String) = IpAddressSnapshot(ipv4Results = listOf(IpAddressProbeResult("test", ip)))
        val original = snapshot("1.1.1.1")
        val state = MutableStateFlow(IpAddressDetectionState(original, snapshot("8.8.8.8")))
        val entry = MutableStateFlow(snapshot("1.1.1.1"))
        val output = MutableStateFlow(emptyMap<MetadataKey, IpMetadata>())
        val calls = mutableListOf<Pair<String, Boolean>>()
        val stopped = mutableSetOf<String>()
        val lookup = object : IpLocationLookup {
            override fun metadata(address: String, cdnProvider: String?,
                                  allowRemote: Boolean, fields: IpLookupSettings, nameCountry: () -> String?) = flow {
                calls.add(address to allowRemote)
                emit(IpMetadata("9.9.9.9"))
                emit(IpMetadata(address))
                try { awaitCancellation() } finally { stopped.add(address) }
            }
        }
        val settings = MutableStateFlow(IpAddressTestSettings())
        val task = launch { collectHomeMetadata(state, entry, settings, flowOf(""), lookup, output) }
        withTimeout(5000) {
            output.first { it.size == 2 }
            entry.value = snapshot("8.8.4.4")
            output.first { it.size == 3 }
            state.value = IpAddressDetectionState(original, snapshot("1.1.1.1"))
            output.first { it.keys.map { key -> key.address }.toSet() == setOf("1.1.1.1", "8.8.4.4") }
        }
        assertEquals(setOf("8.8.8.8"), stopped)
        assertEquals(listOf("1.1.1.1" to false, "8.8.8.8" to true, "8.8.4.4" to true), calls)
        val disabled = IpLookupSettings(regionSources = emptySet(), asn = false)
        withTimeout(5000) {
            settings.value = settings.value.copy(entry = disabled)
            output.first { it.keys.map { key -> key.address }.toSet() == setOf("1.1.1.1") }
            settings.value = settings.value.copy(exit = disabled)
            output.first { it.isEmpty() }
        }
        task.cancelAndJoin()
    }
}
