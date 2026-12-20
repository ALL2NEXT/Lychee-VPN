package io.github.all2next.vpn.modules.node.testing.latency

internal data class UrlProbeResult(
    val delayMs: Int,
    val retryable: Boolean,
)

internal object UrlTestSamplePolicy {
    const val COUNT = 5

    fun summarize(samples: List<Int?>): UrlProbeResult {
        require(samples.isNotEmpty())
        val valid = samples.filterNotNull().filter { it > 0 }
        if (valid.isEmpty()) return UrlProbeResult(-2, false)
        val sorted = valid.sorted()
        val median = ((sorted[(valid.size - 1) / 2].toLong() + sorted[valid.size / 2]) / 2).toInt()
        return UrlProbeResult(median, false)
    }
}
