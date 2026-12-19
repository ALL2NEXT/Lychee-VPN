package io.github.all2next.vpn.modules.node.testing.latency

data class LatencyResult(
    val nodeId: String,
    val latency: Int,
    val isAvailable: Boolean,
    val connectionRefused: Boolean = false,
    val linkLossPercent: Float? = null,
    val jitterMs: Int? = null
)
