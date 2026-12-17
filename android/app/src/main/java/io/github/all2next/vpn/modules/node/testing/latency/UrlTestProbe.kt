package io.github.all2next.vpn.modules.node.testing.latency

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.Socks5HttpProbe

internal data class UrlProbeResult(val delayMs: Int, val retryable: Boolean)

/** 所有核心统一使用暖连接测速、相同截止时间和相同 HTTP 状态判定。 */
internal fun probeEndpoint(
    endpoint: LocalSocksEndpoint,
    url: String,
    warmupTimeoutMs: Long,
    measurementTimeoutMs: Long
): UrlProbeResult = try {
    val result = Socks5HttpProbe.measureLatency(
        endpoint,
        url,
        TestLimits.urlWarmup.snap(warmupTimeoutMs),
        TestLimits.urlMeasurement.snap(measurementTimeoutMs)
    )
    if (result.statusCode in 200..399) UrlProbeResult(result.delayMs, false)
    else UrlProbeResult(-2, result.statusCode == 503 || result.statusCode == 504)
} catch (_: Exception) {
    UrlProbeResult(-2, true)
}
