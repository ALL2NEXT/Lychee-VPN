package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestCandidateSelectorTest {
    private val settings = PreferredConnectionSettings.default()
    private val good = SpeedTestCandidateSelector.Sample("a", 60, 80)

    @Test
    fun bestWaitsForAllSamplesRanksWithWeightsAndRetries() = runBlocking {
        val tested = mutableListOf<String>()
        val attempts = mutableListOf<String>()
        var done = false
        assertTrue(SpeedTestCandidateSelector.select(2, settings, { emit ->
            emit(good.copy(id = "bad", urlTestMs = -2))
            emit(good.copy(id = "b", urlTestMs = 180))
            yield()
            emit(good)
            done = true
        }, { id ->
            assertTrue(done)
            tested.add(id)
            12f
        }, { attempts.add(it); it == "b" }))
        assertEquals(setOf("a", "b"), tested.toSet())
        assertEquals(listOf("a", "b"), attempts)
    }

    @Test
    fun noValidCandidatesNeverTestBandwidthOrConnect() = runBlocking {
        assertFalse(SpeedTestCandidateSelector.select(2, settings, { emit ->
            emit(good.copy(urlTestMs = -2))
        }, { error("unexpected bandwidth") }, { error("unexpected connect") }))
    }
}
