package io.github.all2next.vpn.modules.node.testing.latency

import io.github.all2next.vpn.modules.node.api.PacketLoss
import io.github.all2next.vpn.modules.node.grouping.domain.SpeedTestCandidateSelector
import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class PacketLossTest {
    @Test fun onlyUniqueTimelyRepliesCount() {
        val samples = EchoSamples(20, 1000)
        repeat(20) { samples.sent(it, it * 200L) }
        samples.reply(1, 300)
        samples.reply(0, 350)
        samples.reply(1, 380)
        samples.reply(-1, 400)
        samples.reply(20, 500)
        samples.reply(2, 1401)
        for (i in 3..19) samples.reply(i, i * 200L + 1000)
        assertEquals(19, samples.received)
        assertEquals("5.0%", PacketLoss.label(samples.percent()))
    }

    @Test fun noResponseIsDistinctFromFailureAndZeroLoss() {
        val samples = EchoSamples(5, 1000)
        assertEquals("未测", PacketLoss.label(null))
        assertEquals("检测失败", PacketLoss.label(PacketLoss.FAILED))
        repeat(5) { samples.sent(it, 10) }
        assertEquals("无响应", PacketLoss.label(samples.percent()))
        repeat(5) { samples.reply(it, 100) }
        assertEquals("0.0%", PacketLoss.label(samples.percent()))
    }

    @Test fun lossRankingKeepsTiesStableAndUnknownsLast() {
        val results = listOf("a" to PacketLoss.NO_REPLY, "b" to 5f, "c" to 10f,
            "d" to 0f, "e" to 5f, "f" to PacketLoss.FAILED)
        val defaults = SpeedTestSettings.default()
        assertEquals(listOf("d", "b", "e"), SpeedTestCandidateSelector.retainPacketLoss(results, defaults))
        val percent = defaults.copy(packetLossSelectionMode = SpeedTestSelectionMode.PERCENT, packetLossSelectionValue = 60)
        assertEquals(listOf("d", "b", "e", "c"), SpeedTestCandidateSelector.retainPacketLoss(results, percent))
        assertEquals(listOf("d", "b", "e", "c", "a", "f"),
            SpeedTestCandidateSelector.retainPacketLoss(results, defaults.copy(packetLossSelectionValue = 10)))
    }
}
