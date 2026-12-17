package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.shared.model.RegionSource
import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class MetadataKey(val address: String, val fields: IpLookupSettings, val entryName: Boolean)

internal fun IpLookupSettings.metadataKey(address: String, entry: Boolean) =
    MetadataKey(
        address,
        copy(preferIpv6 = false, cdnFirst = true),
        entry && RegionSource.NAME in regionSources
    )

internal fun IpLookupSettings.originalFields() = copy(regionSources = regionSources - RegionSource.NAME)

private data class Request(val cdn: String?, val allowRemote: Boolean, val nodeName: String?)

private fun requests(
    state: IpAddressDetectionState,
    entry: IpAddressSnapshot,
    settings: IpAddressTestSettings,
    nodeName: String
): Map<MetadataKey, Request> = buildMap {
    val originals = (state.before.ipv4Results + state.before.ipv6Results).mapNotNull { it.normalizedAddress }.toSet()
    fun addSnapshot(snapshot: IpAddressSnapshot, fields: IpLookupSettings, isEntry: Boolean = false) {
        if (!fields.region && !fields.asn) return
        val name = nodeName.takeIf { RegionSource.NAME in fields.regionSources }
        val probes = snapshot.ipv4Results.filter { settings.ipv4Enabled } +
            snapshot.ipv6Results.filter { settings.ipv6Enabled }
        for (probe in probes) {
            val ip = probe.normalizedAddress ?: continue
            if (probe.address == null) continue
            val cdn = probe.cdnProvider.takeIf { fields.cdn && fields.asn && fields.cdnBrand }
            put(fields.metadataKey(ip, isEntry), Request(cdn, ip !in originals, name))
        }
    }
    addSnapshot(state.before, settings.exit.originalFields())
    addSnapshot(entry, settings.entry, isEntry = true)
    addSnapshot(state.after, settings.exit)
}

internal suspend fun collectHomeMetadata(
    state: Flow<IpAddressDetectionState>,
    entry: Flow<IpAddressSnapshot>,
    settings: Flow<IpAddressTestSettings>,
    nodeName: Flow<String>,
    lookup: IpLocationLookup,
    output: MutableStateFlow<Map<MetadataKey, IpMetadata>>
) = coroutineScope {
    val concurrency = Semaphore(4)
    val jobs = mutableMapOf<MetadataKey, Job>()
    var previous = emptyMap<MetadataKey, Request>()
    combine(state, entry, settings, nodeName, ::requests).flowOn(Dispatchers.Default).distinctUntilChanged().collect { addresses ->
        // 新增地址时保留其他地址的查询。移除地址或权限变化时先取消并等待旧任务退出。
        val stale = jobs.keys.filter { previous[it] != addresses[it] }
        val cancelled = stale.mapNotNull { jobs.remove(it) }
        cancelled.forEach { it.cancel() }
        cancelled.joinAll()
        output.update { it.filterKeys(jobs::containsKey) }
        previous = addresses
        for ((key, request) in addresses) {
            if (key in jobs) continue
            jobs[key] = launch {
                concurrency.withPermit {
                    lookup.metadata(key.address, request.cdn, request.allowRemote, key.fields) {
                        request.nodeName?.let { CountryCodeResolver.fromRouteName(it, key.entryName) }
                    }.collect { result ->
                        if (result.address == key.address) output.update { it + (key to result) }
                    }
                }
            }
        }
    }
}
