package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestCandidateSelectorTest {
    private val settings = PreferredConnectionSettings.default()

    @Test
    fun udpProtocolsDoNotRequireTcping() {
        assertTrue(SpeedTestCandidateSelector.tcpingOptional(NodeType.HYSTERIA2))
        assertTrue(SpeedTestCandidateSelector.tcpingOptional(NodeType.TUIC))
        assertFalse(SpeedTestCandidateSelector.tcpingOptional(NodeType.VLESS))
    }

    @Test
    fun afterTcpingDropsTimeoutsKeepsUdpAndSortsByLatency() {
        val result = SpeedTestCandidateSelector.afterTcping(listOf(
            SpeedTestCandidateSelector.Candidate("slow", 200),
            SpeedTestCandidateSelector.Candidate("dead", -2),
            SpeedTestCandidateSelector.Candidate("udp", -2, tcpingOptional = true),
            SpeedTestCandidateSelector.Candidate("fast", 30),
            SpeedTestCandidateSelector.Candidate("same", 30)
        ))
        assertEquals(listOf("fast", "same", "slow", "udp"), result.map { it.id })
    }

    @Test
    fun afterUrlTestDropsFailuresAndSortsByLatency() {
        val result = SpeedTestCandidateSelector.afterUrlTest(listOf(
            SpeedTestCandidateSelector.Sample("b", 180),
            SpeedTestCandidateSelector.Sample("dead", -2),
            SpeedTestCandidateSelector.Sample("a", 80),
            SpeedTestCandidateSelector.Sample("a2", 80)
        ))
        assertEquals(listOf("a", "a2", "b"), result.map { it.id })
    }

    @Test
    fun startsFromFastestUrlTestAndStopsOnceQualified() = runBlocking {
        val tested = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        val result = SpeedTestCandidateSelector.select(settings, listOf(
            SpeedTestCandidateSelector.Sample("slow204", 180),
            SpeedTestCandidateSelector.Sample("fast204", 80)
        ), { id ->
            tested.add(id)
            30f
        }, { id ->
            attempts.add(id)
            true
        })
        assertTrue(result)
        assertEquals(listOf("fast204"), tested)
        assertEquals(listOf("fast204"), attempts)
    }

    @Test
    fun keepsTestingUntilABandwidthQualifiedCandidateIsFound() = runBlocking {
        val tested = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        val result = SpeedTestCandidateSelector.select(settings, listOf(
            SpeedTestCandidateSelector.Sample("fast", 80),
            SpeedTestCandidateSelector.Sample("slow", 180)
        ), { id ->
            tested.add(id)
            if (id == "fast") 3f else 50f
        }, { id ->
            attempts.add(id)
            true
        })
        assertTrue(result)
        assertEquals(listOf("fast", "slow"), tested)
        assertEquals(listOf("slow"), attempts)
    }

    @Test
    fun qualifiedCandidateThatFailsToConnectFallsThroughToNextQualified() = runBlocking {
        val attempts = mutableListOf<String>()
        val result = SpeedTestCandidateSelector.select(settings, listOf(
            SpeedTestCandidateSelector.Sample("first", 80),
            SpeedTestCandidateSelector.Sample("second", 120),
            SpeedTestCandidateSelector.Sample("third", 200)
        ), { 20f }, { id ->
            attempts.add(id)
            id == "second"
        })
        assertTrue(result)
        assertEquals(listOf("first", "second"), attempts)
    }

    @Test
    fun fallsBackToHighestBandwidthWhenNobodyQualifies() = runBlocking {
        val strict = PreferredConnectionSettings(minBandwidthMbps = 100)
        val attempts = mutableListOf<String>()
        val result = SpeedTestCandidateSelector.select(strict, listOf(
            SpeedTestCandidateSelector.Sample("a", 80),
            SpeedTestCandidateSelector.Sample("b", 120),
            SpeedTestCandidateSelector.Sample("c", 200)
        ), { id ->
            when (id) {
                "a" -> 10f
                "b" -> 80f
                else -> 50f
            }
        }, { id ->
            attempts.add(id)
            id == "b"
        })
        assertTrue(result)
        assertEquals(listOf("b"), attempts)
    }

    @Test
    fun fallbackSkipsAlreadyAttemptedQualifiedCandidate() = runBlocking {
        val strict = PreferredConnectionSettings(minBandwidthMbps = 100)
        val attempts = mutableListOf<String>()
        val result = SpeedTestCandidateSelector.select(strict, listOf(
            SpeedTestCandidateSelector.Sample("a", 80),
            SpeedTestCandidateSelector.Sample("b", 120),
            SpeedTestCandidateSelector.Sample("c", 200)
        ), { id ->
            when (id) {
                "a" -> 150f
                "b" -> 80f
                else -> 50f
            }
        }, { id ->
            attempts.add(id)
            id == "b"
        })
        assertTrue(result)
        assertEquals(listOf("a", "b"), attempts)
    }

    @Test
    fun invalidBandwidthIsSkipped() = runBlocking {
        val result = SpeedTestCandidateSelector.select(settings, listOf(
            SpeedTestCandidateSelector.Sample("a", 80),
            SpeedTestCandidateSelector.Sample("b", 120)
        ), { id -> if (id == "a") 0f else 30f }, { it == "b" })
        assertTrue(result)
    }

    @Test
    fun noValidCandidatesNeverTestBandwidthOrConnect() = runBlocking {
        var bandwidthCalled = false
        assertFalse(SpeedTestCandidateSelector.select(settings, listOf(
            SpeedTestCandidateSelector.Sample("dead", -2)
        ), {
            bandwidthCalled = true
            10f
        }, { error("unexpected connect") }))
        assertFalse(bandwidthCalled)
    }
}
