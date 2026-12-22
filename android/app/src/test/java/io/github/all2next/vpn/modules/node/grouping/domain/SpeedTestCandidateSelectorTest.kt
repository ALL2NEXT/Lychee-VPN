package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import io.github.all2next.vpn.modules.node.grouping.domain.SpeedTestCandidateSelector.Sample
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SpeedTestCandidateSelectorTest {
    private val selector = SpeedTestCandidateSelector
    private val settings = PreferredConnectionSettings.default()
    private val good = Sample("a", "JP", 60, 80)

    @Test fun bestWaitsForAllThenRanksAndRetries() = runBlocking {
        val tested = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        var done = false
        assertTrue(selector.select(AutoSelectionPlan.BEST, 2, settings, { emit ->
            emit(good.copy(id = "bad", urlTestMs = -2))
            emit(good.copy(id = "b", urlTestMs = 180))
            yield()
            emit(good)
            done = true
        }, { id, minimum ->
            assertTrue(done)
            assertNull(minimum)
            tested.add(id)
            12f
        }, { attempts.add(it); it == "b" }))
        assertEquals(setOf("a", "b"), tested.toSet())
        assertEquals(listOf("a", "b"), attempts)
    }

    @Test fun qualifiedConnectsBeforeEndAndCancelsProbe() = runBlocking {
        var stopped = false
        val attempts = mutableListOf<String>()
        withTimeout(3000) {
            assertTrue(selector.select(AutoSelectionPlan.QUALIFIED, 1, settings, { emit ->
                try {
                    emit(good)
                    emit(good.copy(id = "b"))
                    awaitCancellation()
                } finally { stopped = true }
            }, { _, minimum -> requireNotNull(minimum) }, { attempts.add(it); it == "b" }))
        }
        assertTrue(stopped)
        assertEquals(listOf("a", "b"), attempts)
    }

    @Test fun regionalLimitsAndFallbackUseCurrentSamples() = runBlocking {
        val tested = mutableListOf<String>()
        assertTrue(selector.select(AutoSelectionPlan.QUALIFIED, 1, settings, { emit ->
            emit(good)
            emit(good.copy(id = "slow", urlTestMs = 300))
            emit(good.copy(id = "far", region = "US", urlTestMs = 300))
        }, { id, _ -> tested.add(id); 2f }, { it == "a" }))
        assertEquals(listOf("a", "far"), tested)
    }

    @Test fun noValidCandidatesNeverConnect() = runBlocking {
        for (plan in AutoSelectionPlan.entries) {
            assertFalse(selector.select(plan, 2, settings, { it(good.copy(urlTestMs = -2)) },
                { _, _ -> error("unexpected bandwidth") }, { error("unexpected connect") }))
        }
    }
}
