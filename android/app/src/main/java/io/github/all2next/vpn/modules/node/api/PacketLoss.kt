package io.github.all2next.vpn.modules.node.api

import java.util.Locale

/** 实测百分比非负，未测试为 null。无回包不能区分禁用 ICMP 和完全丢包。 */
internal object PacketLoss {
    const val NO_REPLY = -1f
    const val FAILED = -2f

    fun label(percent: Float?): String = when (percent) {
        null -> "未测"
        NO_REPLY -> "无响应"
        FAILED -> "检测失败"
        else -> "%.1f%%".format(Locale.ROOT, percent)
    }
}
