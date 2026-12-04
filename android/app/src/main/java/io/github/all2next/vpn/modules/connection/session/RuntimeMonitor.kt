package io.github.all2next.vpn.modules.connection.session

import android.os.SystemClock
import io.github.all2next.vpn.core.engine.CoreSession
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate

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

    @Synchronized fun outboundChanged(owner: Any, ticket: Long) {
        if (matches(owner, ticket)) resetTraffic()
    }

    @Synchronized fun sampleTraffic(owner: Any, ticket: Long, core: CoreSession): RuntimeTrafficRate? {
        if (!matches(owner, ticket)) return null
        return sampler.sample(SystemClock.elapsedRealtime(), core.runtimeTraffic())
    }

    private fun matches(owner: Any, ticket: Long): Boolean =
        session?.let { it.owner === owner && it.ticket == ticket } == true

    private fun resetTraffic() {
        sampler.reset(SystemClock.elapsedRealtime())
    }

    private class Session(val owner: Any, val ticket: Long)
}
