package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.IpMetadata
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

private data class Request(val cdn: String?, val allowRemote: Boolean, val fields: IpLookupSettings)

private fun requests(state: IpAddressDetectionState, entry: IpAddressSnapshot, settings: IpAddressTestSettings): Map<String, Request> = buildMap {
    // An original address is local-only even if the same IP is also returned by another probe.
    for ((snapshot, fields) in listOf(state.before to settings.exit, entry to settings.entry, state.after to settings.exit)) {
        for (probe in snapshot.ipv4Results + snapshot.ipv6Results) {
            val key = probe.normalizedAddress ?: continue
            if (probe.address == null) continue
            val old = get(key)
            val merged = if (old == null) fields else IpLookupSettings(
                region = old.fields.region || fields.region,
                cdn = old.fields.cdn || fields.cdn,
                asn = old.fields.asn || fields.asn
            )
            val cdn = old?.cdn ?: probe.cdnProvider.takeIf { fields.cdn && fields.asn }
            put(key, Request(cdn, snapshot !== state.before && old?.allowRemote != false, merged))
        }
    }
}

internal suspend fun collectHomeMetadata(
    state: Flow<IpAddressDetectionState>,
    entry: Flow<IpAddressSnapshot>,
    settings: Flow<IpAddressTestSettings>,
    lookup: IpLocationLookup,
    output: MutableStateFlow<Map<String, IpMetadata>>
) = coroutineScope {
    val concurrency = Semaphore(4)
    val jobs = mutableMapOf<String, Job>()
    var previous = emptyMap<String, Request>()
    combine(state, entry, settings, ::requests).distinctUntilChanged().collect { addresses ->
        // 新增地址时保留其他地址的查询。移除地址或权限变化时先取消并等待旧任务退出。
        val stale = jobs.keys.filter { previous[it] != addresses[it] }
        val cancelled = stale.mapNotNull { jobs.remove(it) }
        cancelled.forEach { it.cancel() }
        cancelled.joinAll()
        output.update { it.filterKeys(jobs::containsKey) }
        previous = addresses
        for ((key, request) in addresses) {
            if (key in jobs || (!request.fields.region && !request.fields.asn)) continue
            jobs[key] = launch {
                concurrency.withPermit {
                    lookup.metadata(key, request.cdn, request.allowRemote, request.fields).collect { result ->
                        if (result.address == key) output.update { it + (key to result) }
                    }
                }
            }
        }
    }
}
