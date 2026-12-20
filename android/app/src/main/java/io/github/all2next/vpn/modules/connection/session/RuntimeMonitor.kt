package io.github.all2next.vpn.modules.connection.session

import android.os.SystemClock
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.core.engine.CoreTraffic
import io.github.all2next.vpn.core.engine.CoreTrafficSample
import io.github.all2next.vpn.core.engine.sumTraffic
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate

internal data class RuntimeTrafficSnapshot(val rate: RuntimeTrafficRate?, val total: CoreTraffic?)

// Runtime counters are local to the running tunnel, independent of account usage.
internal class SessionTrafficTotal {
    private var previous: CoreTrafficSample? = null
    private var offset: CoreTraffic? = null

    fun update(sample: CoreTrafficSample?): CoreTraffic? {
        val last = previous
        if (sample != null) {
            if (last != null && last.counterGeneration != sample.counterGeneration) {
                offset = sumTraffic(offset, last.total)
            }
            previous = sample
        }
        return sumTraffic(offset, previous?.total)
    }
}

internal class RuntimeMonitor {
    private val sampler = RuntimeTrafficSampler()
    private var session: Session? = null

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

    @Synchronized fun sampleTraffic(owner: Any, ticket: Long, core: CoreSession): RuntimeTrafficSnapshot? {
        val active = session ?: return null
        if (!matches(owner, ticket)) return null
        val samples = core.runtimeTraffic()
        return RuntimeTrafficSnapshot(
            sampler.sample(SystemClock.elapsedRealtime(), samples),
            sumTraffic(active.tun.update(samples?.tun), active.lan.update(samples?.lan))
        )
    }

    private fun matches(owner: Any, ticket: Long): Boolean =
        session?.let { it.owner === owner && it.ticket == ticket } == true

    private fun resetTraffic() {
        sampler.reset(SystemClock.elapsedRealtime())
    }

    private class Session(val owner: Any, val ticket: Long) {
        val tun = SessionTrafficTotal()
        val lan = SessionTrafficTotal()
    }
}
