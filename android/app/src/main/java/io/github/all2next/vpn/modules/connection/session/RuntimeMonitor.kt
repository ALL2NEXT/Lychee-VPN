package io.github.all2next.vpn.modules.connection.session

import android.os.Debug
import android.os.Process
import android.os.SystemClock
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.core.platform.process.NativeRunnerControl
import io.github.all2next.vpn.modules.connection.api.RuntimeMonitorState
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class RuntimeMonitor {
    private val mutableState = MutableStateFlow(RuntimeMonitorState())
    val state = mutableState.asStateFlow()
    private val history = RuntimeTrafficHistory()
    private var session: Session? = null

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            mutableState.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                resetObservation()
                if (visible) NativeRunnerControl.running.collectLatest(::sampleResources)
            }
        }
    }

    @Synchronized fun start(owner: Any, ticket: Long) {
        session = Session(owner, ticket)
        resetTraffic()
    }

    @Synchronized fun stop(owner: Any, ticket: Long? = null) {
        val active = session ?: return
        if (active.owner !== owner || (ticket != null && active.ticket != ticket)) return
        session = null
        resetTraffic()
    }

    @Synchronized fun outboundChanged(owner: Any, ticket: Long) {
        if (matches(owner, ticket)) resetTraffic()
    }

    @Synchronized fun sampleTraffic(owner: Any, ticket: Long, core: CoreSession) {
        if (!matches(owner, ticket) || mutableState.subscriptionCount.value == 0) return
        val now = SystemClock.elapsedRealtime()
        val rate = history.sample(now, core.runtimeTraffic())
        val trend = history.trend(now)
        mutableState.update { it.copy(trafficRate = rate, trafficTrend = trend) }
    }

    private fun matches(owner: Any, ticket: Long): Boolean =
        session?.let { it.owner === owner && it.ticket == ticket } == true

    private fun resetTraffic() {
        val now = SystemClock.elapsedRealtime()
        history.resetRate(now)
        val trend = history.trend(now)
        mutableState.update {
            it.copy(trafficRate = if (session == null) RuntimeTrafficRate.ZERO else null, trafficTrend = trend)
        }
    }

    @Synchronized private fun resetObservation() {
        resetTraffic()
        mutableState.update { it.copy(cpuPercent = null, memoryPssBytes = null) }
    }

    @Synchronized private fun ageDisconnectedTrend(now: Long) {
        if (session == null && mutableState.value.trafficTrend.points.isNotEmpty()) {
            val trend = history.trend(now)
            mutableState.update { it.copy(trafficTrend = trend) }
        }
    }

    private suspend fun sampleResources(runners: List<NativeRunnerControl>) {
        mutableState.update { it.copy(cpuPercent = null, memoryPssBytes = null) }
        var nextCpu = 0L
        var nextPss = 0L
        var priorCpu: CpuReading? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val now = SystemClock.elapsedRealtime()
            ageDisconnectedTrend(now)
            val cpuDue = now >= nextCpu
            val pssDue = now >= nextPss
            if (cpuDue || pssDue) {
                val reading = readResources(runners, cpuDue, pssDue)
                currentCoroutineContext().ensureActive()
                if (mutableState.subscriptionCount.value == 0) return
                if (runners != NativeRunnerControl.running.value) {
                    priorCpu = null
                    delay(1_000)
                    continue
                }
                val cpu = reading.cpuMillis?.let { CpuReading(now, it) }
                val cpuPercent = cpu?.let { current -> priorCpu?.let(current::percentSince) }
                if (cpuDue) {
                    priorCpu = cpu
                    nextCpu = now + 2_000
                }
                if (pssDue) nextPss = now + 5_000
                mutableState.update {
                    it.copy(
                        cpuPercent = if (cpuDue) cpuPercent else it.cpuPercent,
                        memoryPssBytes = if (pssDue) reading.pssKiB?.times(1024) else it.memoryPssBytes
                    )
                }
            }
            delay((minOf(nextCpu, nextPss, now + 1_000) - SystemClock.elapsedRealtime()).coerceAtLeast(1))
        }
    }

    private suspend fun readResources(runners: List<NativeRunnerControl>, cpu: Boolean, pss: Boolean) = coroutineScope {
        val requests = runners.map { runner -> async { runner.sample(cpu, pss) } }
        val appCpu = if (cpu) Process.getElapsedCpuTime().takeIf { it >= 0 } else null
        val appPss = if (pss) runCatching { Debug.getPss() }.getOrNull()?.takeIf { it > 0 } else null
        val native = requests.awaitAll()
        ResourceReading(
            cpuMillis = appCpu?.takeIf { native.all { it?.cpuMillis != null } }
                ?.plus(native.sumOf { it?.cpuMillis ?: 0 }),
            pssKiB = appPss?.takeIf { native.all { it?.pssKiB != null } }
                ?.plus(native.sumOf { it?.pssKiB ?: 0 })
        )
    }

    private class Session(val owner: Any, val ticket: Long)
    private data class ResourceReading(val cpuMillis: Long?, val pssKiB: Long?)

    private data class CpuReading(val elapsedMillis: Long, val cpuMillis: Long) {
        fun percentSince(previous: CpuReading): Double? {
            val duration = elapsedMillis - previous.elapsedMillis
            val used = cpuMillis - previous.cpuMillis
            return if (duration in 1..6_000 && used >= 0) used * 100.0 / duration else null
        }
    }
}
