package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestStageScope
import io.github.all2next.vpn.shared.model.inputScopeFor
import io.github.all2next.vpn.shared.model.isStageEnabled
import io.github.all2next.vpn.shared.model.selectionFor

/** Resolves stage inputs and retains the best ordered results for later stages. */
internal object SpeedTestCandidateSelector {
    /** 前项结果已经按本项测试结果筛选并排序；当前阶段不在测试前截断候选节点。 */
    fun <T> candidatesForStage(
        settings: SpeedTestSettings,
        stage: SpeedTestStage,
        currentGroupCandidates: List<T>,
        previousResults: Map<SpeedTestStage, List<T>>
    ): List<T> {
        require(settings.isStageEnabled(stage)) { "测试阶段未开启：$stage" }
        val candidates = when (val scope = settings.inputScopeFor(stage)) {
            SpeedTestStageScope.CurrentGroup -> currentGroupCandidates
            is SpeedTestStageScope.PreviousResult -> checkNotNull(previousResults[scope.stage]) {
                "前项测试尚未完成：${scope.stage}"
            }
            SpeedTestStageScope.ConnectedNode -> error("当前测速方案不能用单个连接节点作为批量筛选输入")
        }
        return candidates
    }

    fun <T> retainResultsForStage(
        settings: SpeedTestSettings,
        stage: SpeedTestStage,
        orderedResults: List<T>
    ): List<T> {
        require(settings.isStageEnabled(stage)) { "测试阶段未开启：$stage" }
        val selection = settings.selectionFor(stage)
        return takeTop(orderedResults, selection.mode, selection.value)
    }

    /** 丢包率越低越好，同分按上一轮顺序，未响应和失败排在有效结果之后。 */
    fun <T> retainPacketLoss(results: List<Pair<T, Float>>, settings: SpeedTestSettings): List<T> {
        val ranked = results.sortedBy { (_, loss) -> loss.takeIf { it in 0f..100f } ?: Float.POSITIVE_INFINITY }
        return retainResultsForStage(settings, SpeedTestStage.PACKET_LOSS, ranked).map { it.first }
    }

    fun <T> takeTop(
        items: List<T>,
        mode: SpeedTestSelectionMode,
        value: Int
    ): List<T> {
        if (items.isEmpty()) return emptyList()

        val normalizedValue = value.coerceAtLeast(1)
        val count = when (mode) {
            SpeedTestSelectionMode.PERCENT ->
                ((items.size.toLong() * normalizedValue + 99L) / 100L)
                    .toInt()
                    .coerceIn(1, items.size)

            SpeedTestSelectionMode.COUNT -> normalizedValue.coerceAtMost(items.size)
        }
        return items.take(count)
    }
}
