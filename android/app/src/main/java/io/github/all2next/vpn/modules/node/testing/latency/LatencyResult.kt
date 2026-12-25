package io.github.all2next.vpn.modules.node.testing.latency

data class LatencyResult(
    val nodeId: String,
    val latency: Int,
    val isAvailable: Boolean,
    val connectionRefused: Boolean = false,
)

internal data class UrlProbeResult(val delayMs: Int)
