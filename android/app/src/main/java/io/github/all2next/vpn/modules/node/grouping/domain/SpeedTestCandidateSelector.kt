package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings

/**
 * 优选连接的选路规则：
 * TCPing → 204 → 带宽逐级测试。前两级排除超时并按结果从快到慢排序；
 * 带宽按 204 排序依次完整测速，达到最低下载带宽即连接；全部不达标时兜底连带宽最高的一条。
 */
internal object SpeedTestCandidateSelector {
    data class Candidate(
        val id: String,
        val tcpingMs: Int,
        val tcpingOptional: Boolean = false
    )

    data class Sample(
        val id: String,
        val urlTestMs: Int
    )

    /** 只有 UDP/QUIC 传输的协议没有 TCP 监听，TCPing 超时不能当作线路不可用。 */
    fun tcpingOptional(type: NodeType): Boolean = when (type) {
        NodeType.HYSTERIA, NodeType.HYSTERIA2, NodeType.TUIC, NodeType.WIREGUARD, NodeType.MASQUE -> true
        else -> false
    }

    /** TCPing 之后：排除超时（UDP/QUIC 线路不受限），按结果从快到慢排序。 */
    fun afterTcping(candidates: List<Candidate>): List<Candidate> = candidates
        .filter { it.tcpingOptional || it.tcpingMs > 0 }
        .sortedWith(compareBy({ if (it.tcpingMs > 0) it.tcpingMs else Int.MAX_VALUE }, { it.id }))

    /** 204 之后：排除超时/失败，按结果从快到慢排序。 */
    fun afterUrlTest(samples: List<Sample>): List<Sample> = samples
        .filter { it.urlTestMs > 0 }
        .sortedWith(compareBy({ it.urlTestMs }, { it.id }))

    /**
     * 按 204 排序依次测带宽：达到 [PreferredConnectionSettings.minBandwidthMbps] 即连接并停止；
     * 全部测完仍无人达标时，按带宽从高到低兜底连接（已经尝试过的不再重复）。
     */
    suspend fun select(
        settings: PreferredConnectionSettings,
        samples: List<Sample>,
        bandwidth: suspend (String) -> Float,
        connect: suspend (String) -> Boolean
    ): Boolean {
        val ordered = afterUrlTest(samples)
        if (ordered.isEmpty()) return false

        val measured = mutableListOf<Pair<Sample, Float>>()
        val attempted = mutableSetOf<String>()
        for (sample in ordered) {
            val speedMbps = bandwidth(sample.id)
            if (!speedMbps.isFinite() || speedMbps <= 0f) continue
            measured += sample to speedMbps
            if (speedMbps >= settings.minBandwidthMbps) {
                attempted += sample.id
                if (connect(sample.id)) return true
            }
        }
        return measured
            .sortedWith(compareByDescending<Pair<Sample, Float>> { it.second }.thenBy { it.first.id })
            .any { (sample, _) -> sample.id !in attempted && connect(sample.id) }
    }
}
