package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object SpeedTestCandidateSelector {
    const val MIN_MBPS = 5f
    private const val LATENCY_WEIGHT = 30
    private const val SPEED_WEIGHT = 25

    data class Sample(val id: String, val region: String?, val ms: Int) {
        fun score(speed: Float): Double =
            LATENCY_WEIGHT / (1 + ms / 150.0) +
                SPEED_WEIGHT * speed / (speed + 20.0)
    }

    // 用本轮同地区最快值估算线路基础往返时间。首条样本也受上下限约束。
    internal fun latencyLimit(baseline: Int) = (baseline * 1.5 + 40).coerceIn(160.0, 550.0)

    suspend fun select(
        plan: AutoSelectionPlan,
        concurrency: Int,
        probe: suspend (suspend (Sample) -> Unit) -> Unit,
        bandwidth: suspend (String, Float?) -> Float,
        connect: suspend (String) -> Boolean
    ): Boolean = coroutineScope {
        val fast = plan == AutoSelectionPlan.QUALIFIED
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
                if (fast && sample.ms > latencyLimit(base)) {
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
                            val speed = bandwidth(sample.id, MIN_MBPS.takeIf { fast })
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
            if (fast && speed >= MIN_MBPS) {
                if (connect(sample.id)) {
                    producer.cancel()
                    scheduler.cancel()
                    workers.cancel()
                    return@coroutineScope true
                }
            } else ranked.add(sample to speed)
        }
        scheduler.join()
        (ranked + fallback).sortedByDescending { (sample, speed) -> sample.score(speed) }.any { connect(it.first.id) }
    }
}
