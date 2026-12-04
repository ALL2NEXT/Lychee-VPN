package io.github.all2next.vpn.modules.connection.session

import android.os.SystemClock
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.modules.connection.api.RuntimeMonitorState
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
                resetTraffic()
                if (visible) {
                    while (true) {
                        ageDisconnectedTrend(SystemClock.elapsedRealtime())
                        delay(1_000)
                    }
                }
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

    @Synchronized private fun ageDisconnectedTrend(now: Long) {
        if (session == null && mutableState.value.trafficTrend.points.isNotEmpty()) {
            val trend = history.trend(now)
            mutableState.update { it.copy(trafficTrend = trend) }
        }
    }

    private class Session(val owner: Any, val ticket: Long)
}
