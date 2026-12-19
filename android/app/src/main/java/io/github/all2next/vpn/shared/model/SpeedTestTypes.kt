package io.github.all2next.vpn.shared.model

enum class ManualGroupTestStage {
    TCPING,
    URL_TEST,
    PACKET_LOSS,
    BANDWIDTH,
    IP_QUALITY
}

enum class AutoSelectionPlan(val title: String) {
    QUICK("快速测试"),
    BALANCED("均衡测试"),
    FULL("全量测试")
}
