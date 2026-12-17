package io.github.all2next.vpn.shared.model

/** 首页、分组和优选共用测试参数，启用开关只控制优选流程。 */
data class SpeedTestSettings(
    val tcpingEnabled: Boolean = true,
    val urlTestEnabled: Boolean = true,
    val packetLossEnabled: Boolean = false,
    val packetLossCount: Int = 20,
    val packetLossIntervalMs: Int = 200,
    val packetLossTimeoutMs: Int = 1000,
    val packetLossPayloadBytes: Int = 32,
    val packetLossMaxPercent: Int = 5,
    val packetLossConcurrency: Int = 8,
    val bandwidthEnabled: Boolean = false,
    val unlockTestsEnabled: Boolean = false,
    val unlockTestIds: Set<String> = emptySet(),
    val unlockTestConcurrency: Int = 3,
    val unlockTestRequestConcurrency: Int = 4,
    val tcpingSelectionMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val tcpingSelectionValue: Int = 100,
    val urlTestSelectionMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val urlTestSelectionValue: Int = 50,
    val bandwidthSelectionMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val bandwidthSelectionValue: Int = 50,
    val tcpingAutoDeleteTimeoutNodes: Boolean = false,
    val urlTestAutoDeleteTimeoutNodes: Boolean = false,
    val bandwidthAutoDeleteLowSpeedNodes: Boolean = false,
    val bandwidthAutoDeleteThresholdMbps: Int = 10,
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
        fun default() = SpeedTestSettings(
            tcpingSelectionMode = SpeedTestSelectionMode.COUNT,
            tcpingSelectionValue = DEFAULT_COUNT,
            urlTestSelectionMode = SpeedTestSelectionMode.COUNT,
            urlTestSelectionValue = DEFAULT_COUNT
        )

        const val DEFAULT_COUNT = 10
    }
}

fun SpeedTestSettings.isStageEnabled(stage: SpeedTestStage): Boolean = when (stage) {
    SpeedTestStage.TCPING -> tcpingEnabled
    SpeedTestStage.URL_TEST -> urlTestEnabled
    SpeedTestStage.PACKET_LOSS -> packetLossEnabled
    SpeedTestStage.BANDWIDTH -> bandwidthEnabled
    SpeedTestStage.IP_QUALITY -> unlockTestsEnabled
}

val SpeedTestSettings.enabledQualityStages: List<SpeedTestStage>
    get() = SpeedTestStage.entries.filter {
        it.category == SpeedTestCategory.LINK_QUALITY && isStageEnabled(it)
    }

/** 跳过关闭的测试项，后续阶段承接最近一项已开启测试筛选后的线路。 */
fun SpeedTestSettings.inputScopeFor(stage: SpeedTestStage): SpeedTestStageScope {
    val previousStage = SpeedTestStage.entries
        .asSequence()
        .filter { it.number < stage.number && isStageEnabled(it) }
        .filterNot { it == SpeedTestStage.IP_QUALITY && unlockTestIds.isEmpty() }
        .maxByOrNull { it.number }
    return previousStage?.let { SpeedTestStageScope.PreviousResult(it) }
        ?: SpeedTestStageScope.CurrentGroup
}

fun SpeedTestSettings.selectionFor(stage: SpeedTestStage): SpeedTestStageSelection = when (stage) {
    SpeedTestStage.TCPING -> SpeedTestStageSelection(tcpingSelectionMode, tcpingSelectionValue)
    SpeedTestStage.URL_TEST -> SpeedTestStageSelection(urlTestSelectionMode, urlTestSelectionValue)
    SpeedTestStage.BANDWIDTH -> SpeedTestStageSelection(bandwidthSelectionMode, bandwidthSelectionValue)
    else -> error("线路筛选阶段使用检测条件，不使用前 N 个保留数")
}

fun SpeedTestSettings.inputScopeLabel(stage: SpeedTestStage): String = when (val input = inputScopeFor(stage)) {
    SpeedTestStageScope.CurrentGroup -> "当前组"
    is SpeedTestStageScope.PreviousResult -> "${input.stage.number}. ${input.stage.shortTitle} 的可用结果"
    SpeedTestStageScope.ConnectedNode -> "连接后的当前节点（1 个）"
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
    val packetLossMaxPercent = 0..100
    val bandwidthAutoDeleteThresholdMbps = 0..10_000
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
