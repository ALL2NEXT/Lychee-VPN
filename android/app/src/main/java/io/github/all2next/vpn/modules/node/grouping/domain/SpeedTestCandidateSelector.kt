package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.toList
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object SpeedTestCandidateSelector {
    data class Sample(
        val id: String,
        val tcpingMs: Int,
        val urlTestMs: Int
    ) {
        fun score(speed: Float, settings: PreferredConnectionSettings): Double =
            settings.tcpingWeight * latencyScore(tcpingMs) +
                settings.urlTestWeight * latencyScore(urlTestMs) +
                settings.bandwidthWeight * speed / (speed + 20.0)

        private fun latencyScore(ms: Int) =
            if (ms > 0) 1.0 / (1 + ms / 150.0) else 0.0
    }

    suspend fun select(
        concurrency: Int,
        settings: PreferredConnectionSettings,
        probe: suspend (suspend (Sample) -> Unit) -> Unit,
        bandwidth: suspend (String) -> Float,
        connect: suspend (String) -> Boolean
    ): Boolean = coroutineScope {
        val samples = Channel<Sample>(Channel.UNLIMITED)
        probe { samples.send(it) }
        samples.close()
        val candidates = samples.toList().filter { it.urlTestMs > 0 }
        if (candidates.isEmpty()) return@coroutineScope false

        val work = Channel<Sample>(Channel.UNLIMITED)
        val measured = Channel<Pair<Sample, Float>>(Channel.UNLIMITED)
        candidates.forEach { work.send(it) }
        work.close()
        val workers = launch {
            coroutineScope {
                repeat(concurrency.coerceAtLeast(1)) {
                    launch {
                        for (sample in work) {
                            measured.send(sample to bandwidth(sample.id))
                        }
                    }
                }
            }
            measured.close()
        }
        val ranked = measured.toList()
            .filter { (_, speed) -> speed.isFinite() && speed > 0f }
            .sortedByDescending { (sample, speed) -> sample.score(speed, settings) }
        workers.join()
        ranked.any { (sample, _) -> connect(sample.id) }
    }
}
