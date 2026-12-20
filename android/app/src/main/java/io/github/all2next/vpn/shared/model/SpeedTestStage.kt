package io.github.all2next.vpn.shared.model

/** 测试分类和执行顺序共用同一份定义，界面分组不改变执行顺序。 */
enum class SpeedTestCategory(val title: String) {
    LINK_QUALITY("链路质量测试"),
    IP_QUALITY("IP 质量测试")
}

enum class SpeedTestStage(val title: String, val category: SpeedTestCategory) {
    TCPING("tcping", SpeedTestCategory.LINK_QUALITY),
    URL_TEST("204 链路测试", SpeedTestCategory.LINK_QUALITY),
    BANDWIDTH("带宽测速", SpeedTestCategory.LINK_QUALITY),
    IP_QUALITY("解锁测试", SpeedTestCategory.IP_QUALITY);

    val shortTitle: String
        get() = when (this) {
            TCPING -> title
            URL_TEST -> "204 URL"
            BANDWIDTH -> "带宽"
            IP_QUALITY -> "IP 质量"
        }
}
