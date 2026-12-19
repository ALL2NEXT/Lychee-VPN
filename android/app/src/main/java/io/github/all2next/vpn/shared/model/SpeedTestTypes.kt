package io.github.all2next.vpn.shared.model

enum class ManualGroupTestStage {
    TCPING,
    URL_TEST,
    PACKET_LOSS,
    BANDWIDTH,
    IP_QUALITY
}

enum class AutoSelectionPlan(val title: String) {
    QUALIFIED("达标"),
    BEST("最优")
}
