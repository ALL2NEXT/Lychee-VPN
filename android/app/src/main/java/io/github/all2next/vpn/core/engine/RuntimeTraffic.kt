package io.github.all2next.vpn.core.engine

import android.os.SystemClock
import com.google.gson.JsonObject

internal fun JsonObject.readCoreTraffic(): CoreTraffic? = runCatching {
    CoreTraffic(get("upload").asLong, get("download").asLong)
}.getOrNull()?.takeIf { it.upload >= 0 && it.download >= 0 }

/** Keep the raw totals so the monitor can recognize a decrease even between service ticks. */
internal class RuntimeTrafficCounter {
    @Volatile var latest: CoreTrafficSample? = null
        private set

    fun record(event: JsonObject, total: CoreTraffic? = event.readCoreTraffic()) {
        if (total == null) return
        val prior = latest
        val reset = prior != null && (total.upload < prior.total.upload || total.download < prior.total.download)
        val sampledAt = runCatching { event.get("sampleMs")?.asLong }.getOrNull()?.takeIf { it >= 0 }
        latest = CoreTrafficSample(
            total, sampledAt, SystemClock.elapsedRealtime(),
            (prior?.counterGeneration ?: 0L) + if (reset) 1 else 0
        )
    }
}
