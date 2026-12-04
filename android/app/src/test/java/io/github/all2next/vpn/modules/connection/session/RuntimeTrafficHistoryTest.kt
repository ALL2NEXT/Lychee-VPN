package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.CoreTraffic
import io.github.all2next.vpn.core.engine.CoreTrafficSample
import io.github.all2next.vpn.core.engine.CoreTrafficSamples
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeTrafficHistoryTest {
    @Test fun ratesUseEachInboundsActualIntervalAndIgnoreRepeatedSnapshots() {
        val history = RuntimeTrafficHistory()
        val first = CoreTrafficSamples(
            CoreTrafficSample(CoreTraffic(40_000, 50_000), 1000, 1000, 0),
            CoreTrafficSample(CoreTraffic(5_000, 6_000), 2300, 1000, 0)
        )
        assertNull(history.sample(1000, first))
        assertTrue(history.trend(1000).points.isEmpty())

        val second = CoreTrafficSamples(
            CoreTrafficSample(CoreTraffic(40_500, 51_500), 1500, 2500, 0),
            CoreTrafficSample(CoreTraffic(5_400, 6_200), 4300, 2500, 0)
        )
        assertEquals(RuntimeTrafficRate(1200.0, 3100.0), history.sample(2500, second))
        assertEquals(RuntimeTrafficRate(1200.0, 3100.0), history.sample(2600, second))
        assertEquals(1, history.trend(2600).points.size)
    }

    @Test fun resetAndOutboundSwitchStartSeparateSegmentsWithoutInheritedTotals() {
        val history = RuntimeTrafficHistory()
        assertNull(history.sample(1000, samples(1000, 10_000)))
        assertEquals(RuntimeTrafficRate(400.0, 800.0), history.sample(2000, samples(2000, 10_200)))
        assertNull(history.sample(3000, samples(3000, 20_000, generation = 1)))
        assertEquals(RuntimeTrafficRate(100.0, 200.0), history.sample(4000, samples(4000, 20_050, generation = 1)))

        history.resetRate(4500)
        assertNull(history.sample(4500, samples(4000, 20_050, generation = 1)))
        assertNull(history.sample(5000, samples(5000, 200_000, generation = 1)))
        assertEquals(RuntimeTrafficRate(100.0, 200.0), history.sample(6000, samples(6000, 200_050, generation = 1)))
        val points = history.trend(6000).points
        assertEquals(3, points.size)
        assertNotEquals(points[0].segment, points[1].segment)
        assertNotEquals(points[1].segment, points[2].segment)
    }

    @Test fun missingOrStaleInputCreatesAGapAndHistoryIsBoundedAndExpiresWhenIdle() {
        val history = RuntimeTrafficHistory()
        assertNull(history.sample(1, samples(1, 100).copy(lan = null)))
        assertNull(history.sample(1000, samples(1000, 100)))
        assertEquals(RuntimeTrafficRate.ZERO, history.sample(2000, samples(2000, 100)))
        assertNull(history.sample(5001, samples(2000, 100)))
        assertNull(history.sample(6000, samples(6000, 200)))
        for (second in 7..80) {
            val now = second * 1000L
            history.sample(now, samples(now, 200 + second.toLong()))
        }
        val points = history.trend(80_000).points
        assertEquals(60, points.size)
        assertEquals(21_000L, points.first().elapsedMillis)
        history.resetRate(80_001)
        assertEquals(1, history.trend(139_999).points.size)
        assertTrue(history.trend(140_000).points.isEmpty())
    }

    private fun samples(time: Long, bytes: Long, generation: Long = 0): CoreTrafficSamples {
        val sample = CoreTrafficSample(CoreTraffic(bytes, bytes * 2), time, time, generation)
        return CoreTrafficSamples(sample, sample)
    }
}
