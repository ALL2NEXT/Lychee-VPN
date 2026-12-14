package io.github.all2next.vpn.shared.model

/** 测试分类和执行顺序共用同一份定义，界面分组不改变执行顺序。 */
enum class SpeedTestCategory(val title: String) {
    LINK_QUALITY("链路质量测试"),
    IP_QUALITY("IP 质量测试")
}

enum class SpeedTestStage(val number: Int, val title: String, val category: SpeedTestCategory) {
    TCPING(1, "TCPing（可达性）", SpeedTestCategory.LINK_QUALITY),
    URL_TEST(2, "204 URL（连通性）", SpeedTestCategory.LINK_QUALITY),
    PACKET_LOSS(3, "丢包率（ICMP）", SpeedTestCategory.LINK_QUALITY),
    BANDWIDTH(4, "带宽测速", SpeedTestCategory.LINK_QUALITY),
    IP_QUALITY(5, "流媒体与 AI 解锁检测", SpeedTestCategory.IP_QUALITY);

    val shortTitle: String
        get() = when (this) {
            TCPING -> "TCPing"
            URL_TEST -> "204 URL"
            PACKET_LOSS -> "丢包率"
            BANDWIDTH -> "带宽"
            IP_QUALITY -> "IP 质量"
        }
}

/** 每项测试的输入范围由执行顺序推导，避免保存可互相矛盾的阶段作用域配置。 */
sealed interface SpeedTestStageScope {
    data object CurrentGroup : SpeedTestStageScope
    data class PreviousResult(val stage: SpeedTestStage) : SpeedTestStageScope
    data object ConnectedNode : SpeedTestStageScope
}

data class SpeedTestStageSelection(val mode: SpeedTestSelectionMode, val value: Int)
