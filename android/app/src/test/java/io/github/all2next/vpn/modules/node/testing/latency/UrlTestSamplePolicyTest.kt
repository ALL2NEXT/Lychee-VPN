package io.github.all2next.vpn.modules.node.testing.latency

import org.junit.Assert.*
import org.junit.Test

class UrlTestSamplePolicyTest {
    @Test fun medianAndJitterKeepDifferentOrders() {
        val result = UrlTestSamplePolicy.summarize(listOf(100, 10, null, 40, 70))
        assertEquals(55, result.delayMs)
        assertEquals(20f, result.loss)
        assertEquals(50, result.jitter)
    }

    @Test fun noSuccessAndSingleSuccessNeverInventJitter() {
        val failed = UrlTestSamplePolicy.summarize(listOf(null, null))
        assertEquals(100f, failed.loss)
        assertTrue(failed.delayMs < 0)
        assertNull(failed.jitter)
        val partial = UrlTestSamplePolicy.summarize(listOf(10, null))
        assertEquals(10, partial.delayMs)
        assertNull(partial.jitter)
    }
}
