package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedTestCandidateSelectorTest {
    @Test
    fun defaultRulesNarrowCandidatesAtEachStage() {
        val settings = SpeedTestSettings.default()
        val selector = SpeedTestCandidateSelector
        val tcp = selector.retainResultsForStage(settings, SpeedTestStage.TCPING, (1..21).toList())
        val url = selector.retainResultsForStage(settings, SpeedTestStage.URL_TEST, tcp)
        val loss = selector.retainPacketLoss(url.map { it to (20 - it).toFloat() }, settings)
        val fastest = selector.retainResultsForStage(settings, SpeedTestStage.BANDWIDTH, loss.sorted())
        assertEquals(11, tcp.size)
        assertEquals(6, url.size)
        assertEquals(listOf(6, 5, 4), loss)
        assertEquals(listOf(4), fastest)
    }

    @Test
    fun `percentage retains top previous test results for the next stage`() {
        val initial = (1..100).toList()
        val tcpingResults = (81..100).toList()
        val scheme = SpeedTestSettings.default().copy(
            urlTestSelectionMode = SpeedTestSelectionMode.PERCENT, urlTestSelectionValue = 50
        )
        val candidates = SpeedTestCandidateSelector.candidatesForStage(
            scheme, SpeedTestStage.URL_TEST, initial,
            mapOf(SpeedTestStage.TCPING to tcpingResults)
        )
        assertEquals(tcpingResults, candidates)
        assertEquals((81..90).toList(), SpeedTestCandidateSelector.retainResultsForStage(
            scheme, SpeedTestStage.URL_TEST, candidates
        ))
    }

    @Test
    fun `skipped URL stage lets bandwidth retain from TCPing results`() {
        val scheme = SpeedTestSettings.default().copy(
            urlTestEnabled = false, packetLossEnabled = false, bandwidthEnabled = true,
            bandwidthSelectionMode = SpeedTestSelectionMode.COUNT, bandwidthSelectionValue = 2
        )
        val candidates = SpeedTestCandidateSelector.candidatesForStage(
            scheme, SpeedTestStage.BANDWIDTH, (1..100).toList(),
            mapOf(SpeedTestStage.TCPING to listOf(90, 30, 10))
        )
        assertEquals(listOf(90, 30, 10), candidates)
        assertEquals(listOf(90, 30), SpeedTestCandidateSelector.retainResultsForStage(
            scheme, SpeedTestStage.BANDWIDTH, candidates
        ))
    }

    @Test
    fun `URL as first stage tests all initial candidates before retention`() {
        val scheme = SpeedTestSettings.default().copy(
            tcpingEnabled = false, urlTestSelectionMode = SpeedTestSelectionMode.PERCENT, urlTestSelectionValue = 50
        )
        assertEquals(listOf(1, 2, 3, 4, 5), SpeedTestCandidateSelector.candidatesForStage(
            scheme, SpeedTestStage.URL_TEST, listOf(1, 2, 3, 4, 5), emptyMap()
        ))
    }

    @Test(expected = IllegalStateException::class)
    fun `missing predecessor results never silently expand to the initial group`() {
        SpeedTestCandidateSelector.candidatesForStage(
            SpeedTestSettings.default(), SpeedTestStage.URL_TEST, listOf(1, 2, 3), emptyMap()
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unlock tests cannot participate in automatic selection`() {
        SpeedTestCandidateSelector.candidatesForStage(
            SpeedTestSettings.default().copy(unlockTestIds = setOf("netflix")),
            SpeedTestStage.IP_QUALITY, listOf(1, 2, 3), mapOf(SpeedTestStage.URL_TEST to listOf(3, 1))
        )
    }

    @Test
    fun `percentage selects the first rounded up portion`() {
        val result = SpeedTestCandidateSelector.takeTop(
            items = listOf(1, 2, 3, 4, 5),
            mode = SpeedTestSelectionMode.PERCENT,
            value = 50
        )

        assertEquals(listOf(1, 2, 3), result)
    }

    @Test
    fun `count selects the first requested number`() {
        val result = SpeedTestCandidateSelector.takeTop(
            items = listOf(1, 2, 3, 4, 5),
            mode = SpeedTestSelectionMode.COUNT,
            value = 2
        )

        assertEquals(listOf(1, 2), result)
    }

    @Test
    fun `count never exceeds the available nodes`() {
        val result = SpeedTestCandidateSelector.takeTop(
            items = listOf(1, 2),
            mode = SpeedTestSelectionMode.COUNT,
            value = 10
        )

        assertEquals(listOf(1, 2), result)
    }
}
