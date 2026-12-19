package io.github.all2next.vpn.modules.node.testing.latency

internal data class UrlProbeResult(
    val delayMs: Int,
    val retryable: Boolean,
    val loss: Float? = null,
    val jitter: Int? = null
)

internal object UrlTestSamplePolicy {
    const val COUNT = 5

    fun summarize(samples: List<Int?>): UrlProbeResult {
        require(samples.isNotEmpty())
        val valid = samples.filterNotNull().filter { it > 0 }
        val loss = 100f * (samples.size - valid.size) / samples.size
        if (valid.isEmpty()) return UrlProbeResult(-2, false, loss)
        val sorted = valid.sorted()
        val median = ((sorted[(valid.size - 1) / 2].toLong() + sorted[valid.size / 2]) / 2).toInt()
        val jitter = if (valid.size < 2) null else valid.zipWithNext { a, b ->
            kotlin.math.abs(a - b)
        }.average().toInt()
        return UrlProbeResult(median, false, loss, jitter)
    }
}
