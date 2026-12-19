package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.SpeedTestStage

/** 只接收本轮各阶段返回的数值，不读取节点上的历史测速字段。 */
internal object SpeedTestCandidateSelector {
    suspend fun select(
        plan: AutoSelectionPlan,
        nodeIds: Collection<String>,
        measure: suspend (SpeedTestStage, List<String>) -> Map<String, Double>
    ): String? {
        if (nodeIds.isEmpty()) return null
        // 分组的显示顺序可能取决于历史测速，初始平局用稳定 ID 打破。
        var candidates = nodeIds.sorted()
        suspend fun latency(stage: SpeedTestStage): Map<String, Double> {
            val results = measure(stage, candidates)
            val valid = candidates.filter { id -> results[id]?.let { it.isFinite() && it > 0 } == true }
            candidates = if (plan == AutoSelectionPlan.FULL) valid
                else valid.sortedBy(results::getValue).take((valid.size + 1) / 2)
            return results
        }

        val tcp = latency(SpeedTestStage.TCPING)
        if (candidates.isEmpty()) return null
        val url = latency(SpeedTestStage.URL_TEST)
        if (candidates.isEmpty()) return null

        val loss = measure(SpeedTestStage.PACKET_LOSS, candidates)
        candidates = candidates.filter { id -> loss[id]?.let { it >= 0 && it < 100 } == true }
        if (candidates.isEmpty()) return null
        if (plan == AutoSelectionPlan.QUICK) return candidates.minByOrNull(loss::getValue)

        val speed = measure(SpeedTestStage.BANDWIDTH, candidates)
        val finalists = candidates.filter { id -> speed[id]?.let { it.isFinite() && it > 0 } == true }
        if (finalists.isEmpty()) return null
        if (plan == AutoSelectionPlan.BALANCED) return finalists.maxByOrNull(speed::getValue)

        // 归一化范围只包含完成全部测试的节点。相同数值贡献相同分数。
        val scores = finalists.associateWith { 0.0 }.toMutableMap()
        fun addMetric(values: Map<String, Double>, weight: Int, lowerIsBetter: Boolean) {
            val low = finalists.minOf(values::getValue)
            val high = finalists.maxOf(values::getValue)
            if (high == low) return
            for (id in finalists) {
                val value = values.getValue(id)
                val distance = if (lowerIsBetter) high - value else value - low
                scores[id] = scores.getValue(id) + weight * (distance / (high - low))
            }
        }
        addMetric(tcp, 10, lowerIsBetter = true)
        addMetric(url, 35, lowerIsBetter = true)
        addMetric(loss, 20, lowerIsBetter = true)
        addMetric(speed, 35, lowerIsBetter = false)
        return finalists.maxByOrNull(scores::getValue)
    }
}
