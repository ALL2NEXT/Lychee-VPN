package io.github.all2next.vpn.modules.node.testing.latency

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.Socks5HttpProbe
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun probeEndpoint(
    endpoint: LocalSocksEndpoint,
    url: String,
    warmupTimeoutMs: Long,
    measurementTimeoutMs: Long
): UrlProbeResult = try {
    val context = currentCoroutineContext()
    val samples = Socks5HttpProbe.measureSamples(
        endpoint, url, TestLimits.urlWarmup.snap(warmupTimeoutMs),
        TestLimits.urlMeasurement.snap(measurementTimeoutMs), UrlTestSamplePolicy.COUNT
    ) { context.ensureActive() }
    context.ensureActive()
    UrlTestSamplePolicy.summarize(samples.map { it?.takeIf { r -> r.statusCode == 204 }?.delayMs })
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    UrlProbeResult(-2, true)
}
