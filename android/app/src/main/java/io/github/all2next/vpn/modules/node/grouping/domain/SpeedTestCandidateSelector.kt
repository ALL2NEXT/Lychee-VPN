package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object SpeedTestCandidateSelector {
    data class Sample(
        val id: String,
        val region: String?,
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

    // 用本轮同地区最快值估算线路基础往返时间。首条样本也受上下限约束。
    internal fun latencyLimit(baseline: Int, settings: PreferredConnectionSettings) =
        (baseline * settings.latencyFactorPercent / 100.0 + settings.latencyMarginMs)
            .coerceIn(160.0, 550.0)

    suspend fun select(
        plan: AutoSelectionPlan,
        concurrency: Int,
        settings: PreferredConnectionSettings,
        probe: suspend (suspend (Sample) -> Unit) -> Unit,
        bandwidth: suspend (String, Float?) -> Float,
        connect: suspend (String) -> Boolean
    ): Boolean = coroutineScope {
        val fast = plan == AutoSelectionPlan.QUALIFIED
        val scoringSettings = if (fast) PreferredConnectionSettings.default() else settings
        val samples = Channel<Sample>(Channel.UNLIMITED)
        val measured = Channel<Pair<Sample, Float>>(Channel.UNLIMITED)
        val producer = launch {
            try {
                probe { samples.send(it) }
            } finally {
                samples.close()
            }
        }
        val baselines = mutableMapOf<String?, Int>()
        val tcpingBaselines = mutableMapOf<String?, Int>()
        val ranked = mutableListOf<Pair<Sample, Float>>()
        val fallback = mutableListOf<Pair<Sample, Float>>()
        val queue = Channel<Sample>(Channel.UNLIMITED)
        val scheduler = launch {
            if (!fast) producer.join()
            for (sample in samples) {
                if (sample.urlTestMs <= 0) continue
                val urlBase = minOf(baselines[sample.region] ?: sample.urlTestMs, sample.urlTestMs)
                baselines[sample.region] = urlBase
                val tcpingExceeded = if (sample.tcpingMs > 0) {
                    val tcpingBase = minOf(
                        tcpingBaselines[sample.region] ?: sample.tcpingMs,
                        sample.tcpingMs
                    )
                    tcpingBaselines[sample.region] = tcpingBase
                    sample.tcpingMs > latencyLimit(tcpingBase, settings)
                } else {
                    true
                }
                if (fast && (
                        sample.urlTestMs > latencyLimit(urlBase, settings) || tcpingExceeded
                    )
                ) {
                    fallback.add(sample to 0f)
                } else queue.send(sample)
            }
            queue.close()
        }
        val workers = launch {
            coroutineScope {
                repeat(concurrency.coerceAtLeast(1)) {
                    launch {
                        for (sample in queue) {
                            val speed = bandwidth(sample.id, settings.minimumBandwidthMbps.toFloat().takeIf { fast })
                            measured.send(sample to speed)
                        }
                    }
                }
            }
            measured.close()
        }
        for ((sample, speed) in measured) {
            if (!speed.isFinite() || speed <= 0) {
                if (fast) ranked.add(sample to 0f)
                continue
            }
            if (fast && speed >= settings.minimumBandwidthMbps) {
                if (connect(sample.id)) {
                    producer.cancel()
                    scheduler.cancel()
                    workers.cancel()
                    return@coroutineScope true
                }
            } else ranked.add(sample to speed)
        }
        scheduler.join()
        (ranked + fallback).sortedByDescending { (sample, speed) ->
            sample.score(speed, scoringSettings)
        }
            .any { connect(it.first.id) }
    }
}
