package io.github.all2next.vpn.modules.node.testing.latency

import org.junit.Assert.*
import org.junit.Test

class UrlTestSamplePolicyTest {
    @Test fun medianIgnoresFailedRequests() {
        val result = UrlTestSamplePolicy.summarize(listOf(100, 10, null, 40, 70))
        assertEquals(55, result.delayMs)
    }

    @Test fun handlesEmptyAndSingleSuccess() {
        val failed = UrlTestSamplePolicy.summarize(listOf(null, null))
        assertTrue(failed.delayMs < 0)
        val partial = UrlTestSamplePolicy.summarize(listOf(10, null))
        assertEquals(10, partial.delayMs)
    }
}
