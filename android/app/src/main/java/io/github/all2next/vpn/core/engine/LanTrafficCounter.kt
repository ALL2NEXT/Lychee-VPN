package io.github.all2next.vpn.core.engine

import com.google.gson.JsonObject

/** Session totals from the runner, including its final shutdown snapshot. */
internal class LanTrafficCounter(private val eventName: String = "lan-traffic") {
    @Volatile var total: CoreTraffic? = null
        private set

    fun record(event: JsonObject): CoreTraffic? {
        if (event.get("event")?.asString != eventName) return null
        val snapshot = event.readCoreTraffic() ?: return null
        val previous = total
        total = CoreTraffic(
            maxOf(previous?.upload ?: 0, snapshot.upload),
            maxOf(previous?.download ?: 0, snapshot.download)
        )
        return snapshot
    }
}
