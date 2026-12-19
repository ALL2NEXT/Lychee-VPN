package io.github.all2next.vpn.shared.model

/** 首页、分组和优选共用测试参数。 */
data class SpeedTestSettings(
    val packetLossCount: Int = 20,
    val packetLossIntervalMs: Int = 200,
    val packetLossTimeoutMs: Int = 1000,
    val packetLossPayloadBytes: Int = 32,
    val packetLossConcurrency: Int = 8,
    val unlockTestIds: Set<String> = emptySet(),
    val unlockTestConcurrency: Int = 3,
    val unlockTestRequestConcurrency: Int = 4,
    val tcpingTimeoutMs: Long = 2_000L,
    val urlTestWarmupTimeoutMs: Long = 4_000L,
    val urlTestMeasurementTimeoutMs: Long = 2_000L,
    val urlTestUrl: String = UrlTestTargets.DEFAULT_URL,
    val urlTestBackupUrl: String = UrlTestTargets.DEFAULT_BACKUP_URL,
    val bandwidthTestDurationMs: Long = 5_000L,
    val bandwidthTestUrl: String = BandwidthTestTargets.DEFAULT_URL,
    val tcpingConcurrency: Int = 64,
    val urlTestConcurrency: Int = 16,
    val bandwidthTestConcurrency: Int = 1
) {
    companion object {
        fun default() = SpeedTestSettings()
    }
}

internal object TestLimits {
    val tcpingConcurrency = 1..256
    val urlTestConcurrency = 1..64
    val packetLossConcurrency = 1..32
    val bandwidthTestConcurrency = 1..3
    val unlockTestConcurrency = 1..8
    val unlockTestRequestConcurrency = 1..16
    val packetLossCount = 10..100
    val packetLossPayloadBytes = 8..1_200
    val tcpingTimeout = 500L..10_000L step 100L
    val urlWarmup = 1_000L..15_000L step 100L
    val urlMeasurement = 500L..10_000L step 100L
    val lossInterval = 100L..2_000L step 100L
    val lossTimeout = 500L..5_000L step 100L
    val bandwidthDuration = 1_000L..30_000L step 500L
}

internal fun LongProgression.snap(value: Long): Long {
    val offset = value.coerceIn(first, last) - first
    return first + (offset + step / 2) / step * step
}
