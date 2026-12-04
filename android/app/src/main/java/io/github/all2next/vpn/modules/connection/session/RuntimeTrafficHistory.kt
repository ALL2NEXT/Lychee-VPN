package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.CoreTrafficSample
import io.github.all2next.vpn.core.engine.CoreTrafficSamples
import io.github.all2next.vpn.modules.connection.api.RUNTIME_TRAFFIC_WINDOW_MILLIS
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficPoint
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficTrend

/** Used under the monitor lock. History survives a session boundary, while rates are rebaselined. */
internal class RuntimeTrafficHistory {
    private val points = ArrayDeque<RuntimeTrafficPoint>(CAPACITY)
    private val tun = SourceRate()
    private val lan = SourceRate()
    private var boundary = -1L
    private var segment = 0L
    private var contiguous = false

    fun resetRate(now: Long) {
        boundary = now
        tun.clear()
        lan.clear()
        breakTrend()
    }

    fun sample(now: Long, samples: CoreTrafficSamples?): RuntimeTrafficRate? {
        val tunChanged = tun.update(samples?.tun, now, boundary)
        val lanChanged = lan.update(samples?.lan, now, boundary)
        val fromTun = tun.rate
        val fromLan = lan.rate
        if (fromTun == null || fromLan == null) {
            breakTrend()
            return null
        }
        val combined = RuntimeTrafficRate(
            fromTun.uploadBytesPerSecond + fromLan.uploadBytesPerSecond,
            fromTun.downloadBytesPerSecond + fromLan.downloadBytesPerSecond
        )
        if (tunChanged || lanChanged) {
            if (points.size == CAPACITY) points.removeFirst()
            points.addLast(RuntimeTrafficPoint(now, combined, segment))
            contiguous = true
        }
        return combined
    }

    fun trend(now: Long): RuntimeTrafficTrend {
        while (points.firstOrNull()?.let { now - it.elapsedMillis >= RUNTIME_TRAFFIC_WINDOW_MILLIS } == true) {
            points.removeFirst()
        }
        return if (points.isEmpty()) RuntimeTrafficTrend() else RuntimeTrafficTrend(now, points.toList())
    }

    private fun breakTrend() {
        if (contiguous) segment++
        contiguous = false
    }

    private class SourceRate {
        private var previous: CoreTrafficSample? = null
        var rate: RuntimeTrafficRate? = null
            private set

        fun clear() {
            previous = null
            rate = null
        }

        fun update(sample: CoreTrafficSample?, now: Long, boundary: Long): Boolean {
            if (sample == null || sample.receivedAtMillis <= boundary || now - sample.receivedAtMillis > MAX_INTERVAL_MILLIS) {
                clear()
                return false
            }
            val baseline = previous
            if (sample === baseline) return false
            previous = sample
            rate = baseline?.let { measure(it, sample) }
            return true
        }

        private fun measure(before: CoreTrafficSample, after: CoreTrafficSample): RuntimeTrafficRate? {
            val elapsed = if (before.sampledAtMillis != null && after.sampledAtMillis != null) {
                after.sampledAtMillis - before.sampledAtMillis
            } else {
                after.receivedAtMillis - before.receivedAtMillis
            }
            val upload = after.total.upload - before.total.upload
            val download = after.total.download - before.total.download
            if (elapsed !in 500..MAX_INTERVAL_MILLIS || after.counterGeneration != before.counterGeneration ||
                upload < 0 || download < 0
            ) return null
            return RuntimeTrafficRate(upload * 1000.0 / elapsed, download * 1000.0 / elapsed)
        }
    }

    private companion object {
        const val CAPACITY = 60
        const val MAX_INTERVAL_MILLIS = 3_000L
    }
}
