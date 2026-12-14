package io.github.all2next.vpn.shared.model

/** 首页、分组和优选共用测试参数，启用开关只控制优选流程。 */
data class SpeedTestSettings(
    val stageOrder: List<SpeedTestStage> = SpeedTestStage.entries,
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
    val unlockTestConcurrencyMode: SpeedTestSelectionMode = SpeedTestSelectionMode.COUNT,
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
    val tcpingTimeoutMs: Long = 1_000L,
    val urlTestWarmupTimeoutMs: Long = 4_000L,
    val urlTestMeasurementTimeoutMs: Long = 1_000L,
    val urlTestUrl: String = UrlTestTargets.DEFAULT_URL,
    val urlTestBackupUrl: String = UrlTestTargets.DEFAULT_BACKUP_URL,
    val bandwidthTestDurationMs: Long = 3_000L,
    val bandwidthTestUrl: String = BandwidthTestTargets.DEFAULT_URL,
    val tcpingConcurrencyMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val tcpingConcurrency: Int = 30,
    val urlTestConcurrencyMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val urlTestConcurrency: Int = 30,
    val bandwidthTestConcurrencyMode: SpeedTestSelectionMode = SpeedTestSelectionMode.PERCENT,
    val bandwidthTestConcurrency: Int = 30
) {
    companion object {
        const val MAX_PRE_VPN_TEST_CONCURRENCY = 32

        fun default() = SpeedTestSettings(
            tcpingEnabled = true,
            urlTestEnabled = true,
            bandwidthEnabled = false,
            tcpingSelectionMode = SpeedTestSelectionMode.COUNT,
            tcpingSelectionValue = 10,
            urlTestSelectionMode = SpeedTestSelectionMode.COUNT,
            urlTestSelectionValue = 10,
            tcpingTimeoutMs = 1_000L,
            urlTestWarmupTimeoutMs = 4_000L,
            urlTestMeasurementTimeoutMs = 1_000L,
            urlTestUrl = UrlTestTargets.DEFAULT_URL,
            urlTestBackupUrl = UrlTestTargets.DEFAULT_BACKUP_URL,
            tcpingConcurrencyMode = SpeedTestSelectionMode.PERCENT,
            tcpingConcurrency = 30,
            urlTestConcurrencyMode = SpeedTestSelectionMode.PERCENT,
            urlTestConcurrency = 30,
            bandwidthTestConcurrencyMode = SpeedTestSelectionMode.PERCENT,
            bandwidthTestConcurrency = 30
        )
    }
}

/** 保持已有拖动顺序，并把数据缺失的测试项补到列表末尾。 */
fun normalizeSpeedTestStageOrder(order: List<SpeedTestStage>): List<SpeedTestStage> {
    val uniqueOrder = order.distinct()
    val stages = (uniqueOrder + SpeedTestStage.entries.filterNot(uniqueOrder::contains)).toMutableList()
    if (SpeedTestStage.PACKET_LOSS !in uniqueOrder) {
        stages.remove(SpeedTestStage.PACKET_LOSS)
        stages.add(stages.indexOf(SpeedTestStage.BANDWIDTH), SpeedTestStage.PACKET_LOSS)
    }
    return stages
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
