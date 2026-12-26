package io.github.all2next.vpn.shared.model

/** 首页、分组和优选共用测试参数。 */
data class SpeedTestSettings(
    val unlockTestIds: Set<String> = emptySet(),
    val unlockTestConcurrency: Int = 3,
    val unlockTestRequestConcurrency: Int = 4,
    val tcpingTimeoutMs: Long = 2_000L,
    val urlTestTimeoutMs: Long = 5_000L,
    val urlTestUrl: String = UrlTestTargets.DEFAULT_URL,
    val bandwidthTestDurationMs: Long = 5_000L,
    val bandwidthTestUrl: String = BandwidthTestTargets.DEFAULT_URL,
    val tcpingConcurrency: Int = 64,
    val urlTestConcurrency: Int = 16,
    val bandwidthTestConcurrency: Int = 1,
    val policyIntervalSeconds: Long = 180,
    val policyToleranceMs: Long = 50,
    val policyIdleSeconds: Long = 1800
) {
    companion object {
        fun default() = SpeedTestSettings()
    }
}

internal object TestLimits {
    val tcpingConcurrency = 1..256
    val urlTestConcurrency = 1..64
    val bandwidthTestConcurrency = 1..3
    val unlockTestConcurrency = 1..8
    val unlockTestRequestConcurrency = 1..16
    val tcpingTimeout = 500L..10_000L step 100L
    val policyInterval = 10L..86400L
    val policyTolerance = 1L..65535L
    val policyIdle = 10L..604800L
    val urlTestTimeout = 1_000L..15_000L step 100L
    val bandwidthDuration = 1_000L..30_000L step 500L
}

internal fun LongProgression.snap(value: Long): Long {
    val offset = value.coerceIn(first, last) - first
    return first + (offset + step / 2) / step * step
}
