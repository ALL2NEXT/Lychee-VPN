package io.github.all2next.vpn.modules.home.application

import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.home.data.IpMetadata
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

private fun requests(
    state: IpAddressDetectionState,
    entry: IpAddressSnapshot,
    settings: IpAddressTestSettings,
): Set<String> = buildSet {
    fun addSnapshot(snapshot: IpAddressSnapshot) {
        val probes = snapshot.ipv4Results.filter { settings.ipv4Enabled } +
            snapshot.ipv6Results.filter { settings.ipv6Enabled }
        for (probe in probes) {
            val ip = probe.normalizedAddress ?: continue
            if (probe.address == null) continue
            add(ip)
        }
    }
    addSnapshot(state.before)
    addSnapshot(entry)
    addSnapshot(state.after)
}

internal suspend fun collectHomeMetadata(
    state: Flow<IpAddressDetectionState>,
    entry: Flow<IpAddressSnapshot>,
    settings: Flow<IpAddressTestSettings>,
    lookup: suspend (String) -> IpMetadata,
    output: MutableStateFlow<Map<String, IpMetadata>>,
    source: IpAddressProbeSource = IpAddressProbeSource.IPWHOIS
) = coroutineScope {
    val concurrency = Semaphore(4)
    val jobs = mutableMapOf<String, Job>()
    combine(state, entry, settings) { current, node, options ->
        if (source in options.enabledProbeSources) requests(current, node, options) else emptySet()
    }.flowOn(Dispatchers.Default).distinctUntilChanged().collect { addresses ->
        // 只取消消失的地址，原始、入口和出口共享相同 IP 的任务。
        val stale = jobs.keys - addresses
        val cancelled = stale.mapNotNull { jobs.remove(it) }
        cancelled.forEach { it.cancel() }
        cancelled.joinAll()
        output.update { it.filterKeys(jobs::containsKey) }
        for (key in addresses) {
            if (key in jobs) continue
            jobs[key] = launch {
                concurrency.withPermit {
                    val result = lookup(key)
                    output.update { it + (key to result) }
                }
            }
        }
    }
}

internal fun mergeIpMetadata(
    who: Map<String, IpMetadata>,
    lark: Map<String, IpMetadata>
): Map<String, IpMetadata> = (who.keys + lark.keys).associateWith { ip ->
    val primary = who[ip]
    val extra = lark[ip]
    IpMetadata(
        primary?.country ?: extra?.country,
        primary?.asn ?: extra?.asn,
        primary?.organization ?: extra?.organization,
        extra?.ipLarkFields.orEmpty()
    )
}
