package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.IpMetadata
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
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

private data class Request(val cdn: String?, val allowRemote: Boolean)

private fun requests(state: IpAddressDetectionState, entry: IpAddressSnapshot): Map<String, Request> = buildMap {
    // An original address is local-only even if the same IP is also returned by another probe.
    for (snapshot in listOf(state.before, entry, state.after)) {
        for (probe in snapshot.ipv4Results + snapshot.ipv6Results) {
            val key = probe.normalizedAddress ?: continue
            if (probe.address != null && key !in this) put(key, Request(probe.cdnProvider, snapshot !== state.before))
        }
    }
}

internal suspend fun collectHomeMetadata(
    state: Flow<IpAddressDetectionState>,
    entry: Flow<IpAddressSnapshot>,
    lookup: IpLocationLookup,
    output: MutableStateFlow<Map<String, IpMetadata>>
) = coroutineScope {
    val concurrency = Semaphore(4)
    val jobs = mutableMapOf<String, Job>()
    var previous = emptyMap<String, Request>()
    var lastRules = emptyList<RegionLookupMethod>()
    combine(state, entry, lookup.lookupRules) { current, input, rules ->
        requests(current, input) to rules
    }.distinctUntilChanged().collect { (addresses, rules) ->
        // 新增地址时保留其他地址的查询。移除地址或权限变化时先取消并等待旧任务退出。
        val stale = jobs.keys.filter { rules != lastRules || previous[it] != addresses[it] }
        val cancelled = stale.mapNotNull { jobs.remove(it) }
        cancelled.forEach { it.cancel() }
        cancelled.joinAll()
        output.update { it.filterKeys(jobs::containsKey) }
        previous = addresses
        lastRules = rules
        for ((key, request) in addresses) {
            if (key in jobs) continue
            jobs[key] = launch {
                concurrency.withPermit {
                    lookup.metadata(key, request.cdn, rules, request.allowRemote).collect { result ->
                        if (result.address == key) output.update { it + (key to result) }
                    }
                }
            }
        }
    }
}
