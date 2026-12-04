package io.github.all2next.vpn.modules.connection.api

internal const val RUNTIME_TRAFFIC_WINDOW_MILLIS = 60_000L

internal data class RuntimeTrafficRate(val uploadBytesPerSecond: Double, val downloadBytesPerSecond: Double) {
    companion object {
        val ZERO = RuntimeTrafficRate(0.0, 0.0)
    }
}

internal data class RuntimeTrafficPoint(
    val elapsedMillis: Long,
    val rate: RuntimeTrafficRate,
    val segment: Long
)

internal data class RuntimeTrafficTrend(
    val elapsedMillis: Long = 0,
    val points: List<RuntimeTrafficPoint> = emptyList()
)

internal data class RuntimeMonitorState(
    val trafficRate: RuntimeTrafficRate? = RuntimeTrafficRate.ZERO,
    val trafficTrend: RuntimeTrafficTrend = RuntimeTrafficTrend(),
    /** 100% means one logical CPU core was fully occupied during the interval. */
    val cpuPercent: Double? = null,
    val memoryPssBytes: Long? = null
)
