package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.CoreTrafficSample
import io.github.all2next.vpn.core.engine.CoreTrafficSamples
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate

/** Used under the monitor lock to derive local rates from disjoint TUN and LAN counters. */
internal class RuntimeTrafficSampler {
    private val tun = SourceRate()
    private val lan = SourceRate()
    private var boundary = -1L

    fun reset(now: Long) {
        boundary = now
        tun.clear()
        lan.clear()
    }

    fun sample(now: Long, samples: CoreTrafficSamples?): RuntimeTrafficRate? {
        val fromTun = tun.update(samples?.tun, now, boundary)
        val fromLan = lan.update(samples?.lan, now, boundary)
        if (fromTun == null || fromLan == null) {
            return null
        }
        return RuntimeTrafficRate(
            fromTun.uploadBytesPerSecond + fromLan.uploadBytesPerSecond,
            fromTun.downloadBytesPerSecond + fromLan.downloadBytesPerSecond
        )
    }

    private class SourceRate {
        private var previous: CoreTrafficSample? = null

        fun clear() {
            previous = null
            lastRate = null
        }

        fun update(sample: CoreTrafficSample?, now: Long, boundary: Long): RuntimeTrafficRate? {
            if (sample == null || sample.receivedAtMillis <= boundary || now - sample.receivedAtMillis > MAX_INTERVAL_MILLIS) {
                clear()
                return null
            }
            val baseline = previous
            if (sample === baseline) return lastRate
            previous = sample
            lastRate = baseline?.let { measure(it, sample) }
            return lastRate
        }

        private var lastRate: RuntimeTrafficRate? = null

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
        const val MAX_INTERVAL_MILLIS = 3_000L
    }
}
