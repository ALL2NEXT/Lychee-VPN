package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object SpeedTestCandidateSelector {
    data class Sample(val id: String, val region: String?, val ms: Int) {
        fun score(speed: Float, latencyWeight: Int, bandwidthWeight: Int): Double =
            latencyWeight / (1 + ms / 150.0) +
                bandwidthWeight * speed / (speed + 20.0)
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
        val defaultWeights = PreferredConnectionSettings.default()
        val latencyWeight = if (fast) defaultWeights.latencyWeight else settings.latencyWeight
        val bandwidthWeight = if (fast) defaultWeights.bandwidthWeight else settings.bandwidthWeight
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
        val ranked = mutableListOf<Pair<Sample, Float>>()
        val fallback = mutableListOf<Pair<Sample, Float>>()
        val queue = Channel<Sample>(Channel.UNLIMITED)
        val scheduler = launch {
            if (!fast) producer.join()
            for (sample in samples) {
                if (sample.ms <= 0) continue
                val base = minOf(baselines[sample.region] ?: sample.ms, sample.ms)
                baselines[sample.region] = base
                if (fast && sample.ms > latencyLimit(base, settings)) {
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
            sample.score(speed, latencyWeight, bandwidthWeight)
        }
            .any { connect(it.first.id) }
    }
}
