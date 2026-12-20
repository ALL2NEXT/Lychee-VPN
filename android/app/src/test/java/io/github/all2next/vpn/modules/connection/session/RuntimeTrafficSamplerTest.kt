package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.core.engine.CoreTraffic
import io.github.all2next.vpn.core.engine.CoreTrafficSample
import io.github.all2next.vpn.core.engine.CoreTrafficSamples
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficRate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeTrafficSamplerTest {
    @Test fun sessionTotalSurvivesMissingSamplesAndCounterRestart() {
        val counter = SessionTrafficTotal()
        val first = CoreTrafficSample(CoreTraffic(200, 500), 1000, 1000, 0)
        assertNull(counter.update(null))
        assertEquals(first.total, counter.update(first))
        assertEquals(first.total, counter.update(null))
        val next = CoreTrafficSample(CoreTraffic(40, 60), 2000, 2000, 1)
        assertEquals(CoreTraffic(240, 560), counter.update(next))
        assertEquals(CoreTraffic(240, 560), counter.update(next))
    }

    @Test fun ratesUseEachInboundsActualIntervalAndIgnoreRepeatedSnapshots() {
        val sampler = RuntimeTrafficSampler()
        val first = CoreTrafficSamples(
            CoreTrafficSample(CoreTraffic(40_000, 50_000), 1000, 1000, 0),
            CoreTrafficSample(CoreTraffic(5_000, 6_000), 2300, 1000, 0)
        )
        assertNull(sampler.sample(1000, first))

        val second = CoreTrafficSamples(
            CoreTrafficSample(CoreTraffic(40_500, 51_500), 1500, 2500, 0),
            CoreTrafficSample(CoreTraffic(5_400, 6_200), 4300, 2500, 0)
        )
        assertEquals(RuntimeTrafficRate(1200.0, 3100.0), sampler.sample(2500, second))
        assertEquals(RuntimeTrafficRate(1200.0, 3100.0), sampler.sample(2600, second))
    }

    @Test fun resetAndCounterRestartStartNewRateBaselines() {
        val sampler = RuntimeTrafficSampler()
        assertNull(sampler.sample(1000, samples(1000, 10_000)))
        assertEquals(RuntimeTrafficRate(400.0, 800.0), sampler.sample(2000, samples(2000, 10_200)))
        assertNull(sampler.sample(3000, samples(3000, 20_000, generation = 1)))
        assertEquals(RuntimeTrafficRate(100.0, 200.0), sampler.sample(4000, samples(4000, 20_050, generation = 1)))

        sampler.reset(4500)
        assertNull(sampler.sample(4500, samples(4000, 20_050, generation = 1)))
        assertNull(sampler.sample(5000, samples(5000, 200_000, generation = 1)))
        assertEquals(RuntimeTrafficRate(100.0, 200.0), sampler.sample(6000, samples(6000, 200_050, generation = 1)))
    }

    @Test fun missingAndStaleInputsAreUnavailableUntilFreshCountersRecover() {
        val sampler = RuntimeTrafficSampler()
        assertNull(sampler.sample(1, samples(1, 100).copy(lan = null)))
        assertNull(sampler.sample(1000, samples(1000, 100)))
        assertEquals(RuntimeTrafficRate(0.0, 0.0), sampler.sample(2000, samples(2000, 100)))
        assertNull(sampler.sample(5001, samples(2000, 100)))
        assertNull(sampler.sample(6000, samples(6000, 200)))
        assertEquals(RuntimeTrafficRate(100.0, 200.0), sampler.sample(7000, samples(7000, 250)))
    }

    private fun samples(time: Long, bytes: Long, generation: Long = 0): CoreTrafficSamples {
        val sample = CoreTrafficSample(CoreTraffic(bytes, bytes * 2), time, time, generation)
        return CoreTrafficSamples(sample, sample)
    }
}
