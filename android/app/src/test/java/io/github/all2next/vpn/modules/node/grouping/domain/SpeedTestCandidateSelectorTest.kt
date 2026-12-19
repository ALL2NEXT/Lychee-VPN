package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.SpeedTestStage.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedTestCandidateSelectorTest {
    private val stages = listOf(TCPING, URL_TEST, PACKET_LOSS, BANDWIDTH)

    @Test fun bothLatencyCutsUseOnlyValidResultsAndRoundUp() = runBlocking {
        val ids = ('a'..'l').map { it.toString() }
        val winner = SpeedTestCandidateSelector.select(AutoSelectionPlan.QUICK, ids) { stage, input ->
            when (stage) {
                TCPING -> {
                    assertEquals(ids, input)
                    ids.associateWith { 10.0 - ids.indexOf(it) }
                }
                URL_TEST -> {
                    assertEquals(listOf("j", "i", "h", "g", "f"), input)
                    mapOf("j" to -2.0, "i" to 20.0, "h" to 10.0, "g" to 5.0)
                }
                PACKET_LOSS -> {
                    assertEquals(listOf("g", "h"), input)
                    mapOf("h" to 0.0, "g" to 1.0)
                }
                else -> error("Unexpected stage $stage")
            }
        }
        assertEquals("h", winner)
    }

    @Test fun balancedTestsAllResponsiveNodesAndRejectsBadSpeeds() = runBlocking {
        val ids = (10..34).map { it.toString() }
        val winner = SpeedTestCandidateSelector.select(AutoSelectionPlan.BALANCED, ids) { stage, input ->
            when (stage) {
                TCPING, URL_TEST -> input.associateWith { it.toDouble() }
                PACKET_LOSS -> {
                    assertEquals(ids.take(7), input)
                    input.zip(listOf(-1.0, -2.0, 0.0, 5.0, 8.0, 10.0, 30.0)).toMap()
                }
                BANDWIDTH -> {
                    assertEquals(ids.subList(2, 7), input)
                    input.zip(listOf(0.0, Double.POSITIVE_INFINITY, Double.NaN, 2.0, 8.0)).toMap()
                }
                else -> error("Unexpected stage")
            }
        }
        assertEquals("16", winner)
    }

    @Test fun singleCandidateStillCompletesEveryRequiredStage() = runBlocking {
        for (plan in AutoSelectionPlan.entries) {
            val visited = mutableListOf<SpeedTestStage>()
            val winner = SpeedTestCandidateSelector.select(plan, listOf("x")) { stage, _ ->
                visited.add(stage)
                mapOf("x" to 1.0)
            }
            assertEquals("x", winner)
            assertEquals(if (plan == AutoSelectionPlan.QUICK) stages.take(3) else stages, visited)
        }
    }

    @Test fun stopsAtFirstEmptyStageWithoutReusingPreviousResults() = runBlocking {
        for ((index, failed) in stages.withIndex()) {
            val visited = mutableListOf<SpeedTestStage>()
            val winner = SpeedTestCandidateSelector.select(AutoSelectionPlan.FULL, listOf("x")) { stage, _ ->
                visited.add(stage)
                mapOf("x" to if (stage == failed) -1.0 else 1.0)
            }
            assertNull(winner)
            assertEquals(stages.take(index + 1), visited)
        }
        assertNull(SpeedTestCandidateSelector.select(AutoSelectionPlan.QUICK, emptyList()) { _, _ -> error("empty") })
    }

    @Test fun fullNormalizesOnlyFinalistsAndDoesNotTruncate() = runBlocking {
        val ids = listOf("a", "b", "c", "d")
        val winner = SpeedTestCandidateSelector.select(AutoSelectionPlan.FULL, ids) { stage, input ->
            assertEquals(ids, input)
            val values = when (stage) {
                TCPING -> listOf(1.0, 100.0, 100.0, 1.0)
                URL_TEST -> listOf(90.0, 10.0, 90.0, 9999.0)
                PACKET_LOSS -> listOf(0.0, 1.0, 1.0, 0.0)
                BANDWIDTH -> listOf(1.0, 5.0, 11.0, 0.0)
                else -> error("Unexpected stage")
            }
            ids.zip(values).toMap()
        }
        // a = 30, b = 35 + 14, c = 35。带宽失败的 d 不参与 204 的归一化。
        assertEquals("b", winner)
    }

    @Test fun fullEliminatesFailuresBeforeEachNextStage() = runBlocking {
        val ids = listOf("a", "b", "c", "d", "e")
        val winner = SpeedTestCandidateSelector.select(AutoSelectionPlan.FULL, ids) { stage, input ->
            assertEquals(ids.drop(stages.indexOf(stage)), input)
            input.associateWith { id ->
                if (id != input.first()) 1.0 else when (stage) {
                    TCPING -> 0.0
                    URL_TEST -> -2.0
                    PACKET_LOSS -> -1.0
                    BANDWIDTH -> 0.0
                    else -> error("Unexpected stage")
                }
            }
        }
        assertEquals("e", winner)
    }

    @Test fun cancellationPropagatesWithoutTryingAnotherStage() = runBlocking {
        val cancelled = kotlin.coroutines.cancellation.CancellationException("stop")
        try {
            SpeedTestCandidateSelector.select(AutoSelectionPlan.FULL, listOf("x")) { stage, _ ->
                assertEquals(TCPING, stage)
                throw cancelled
            }
            error("Cancellation was ignored")
        } catch (error: kotlin.coroutines.cancellation.CancellationException) {
            assertEquals(cancelled, error)
        }
    }

    @Test fun tiesDoNotDependOnCachedSortOrder() = runBlocking {
        for (plan in AutoSelectionPlan.entries) {
            val winner = SpeedTestCandidateSelector.select(plan, listOf("z", "a")) { _, ids ->
                ids.associateWith { 1.0 }
            }
            assertEquals("a", winner)
        }
    }
}
