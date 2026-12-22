package io.github.all2next.vpn.shared.model

enum class SpeedTestStage(val title: String) {
    TCPING("tcping"),
    URL_TEST("204 链路测试"),
    BANDWIDTH("带宽测速"),
    IP_QUALITY("解锁测试");

    val shortTitle: String
        get() = when (this) {
            TCPING -> title
            URL_TEST -> "204 URL"
            BANDWIDTH -> "带宽"
            IP_QUALITY -> "IP 质量"
        }
}
