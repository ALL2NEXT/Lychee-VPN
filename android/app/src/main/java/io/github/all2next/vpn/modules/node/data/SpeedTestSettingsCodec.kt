package io.github.all2next.vpn.modules.node.data

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import androidx.datastore.preferences.core.Preferences
import org.json.JSONArray
import org.json.JSONObject
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.UrlTestTargets
import io.github.all2next.vpn.shared.model.UnlockTestCatalog

internal object SpeedTestSettingsCodec {
    internal fun decodeSpeedTestSettings(
        preferences: Preferences,
        settingsKey: Preferences.Key<String>
    ): SpeedTestSettings {
        val defaults = SpeedTestSettings.default()
        val stored = preferences[settingsKey]?.takeIf(String::isNotBlank)
            ?: return defaults

        return runCatching {
            val item = JSONObject(stored)
            SpeedTestSettings(
                unlockTestIds = item.optJSONArray("unlockTestIds")?.let { ids ->
                    buildSet {
                        repeat(ids.length()) { index ->
                            canonicalUnlockTestId(ids.optString(index).trim())
                                .takeIf { id -> UnlockTestCatalog.definitions.any { it.id == id } }
                                ?.let(::add)
                        }
                    }
                } ?: defaults.unlockTestIds,
                unlockTestConcurrency = item.optInt(
                    "unlockTestConcurrency",
                    defaults.unlockTestConcurrency
                ),
                unlockTestRequestConcurrency = item.optInt(
                    "unlockTestRequestConcurrency",
                    defaults.unlockTestRequestConcurrency
                ),
                tcpingTimeoutMs = item.optLong("tcpingTimeoutMs", defaults.tcpingTimeoutMs),
                urlTestTimeoutMs = item.optLong("urlTestTimeoutMs", defaults.urlTestTimeoutMs),
                policyIntervalSeconds = item.optLong("policyIntervalSeconds", defaults.policyIntervalSeconds),
                policyToleranceMs = item.optLong("policyToleranceMs", defaults.policyToleranceMs),
                policyIdleSeconds = item.optLong("policyIdleSeconds", defaults.policyIdleSeconds),
                urlTestUrl = item.optString("urlTestUrl", defaults.urlTestUrl),
                bandwidthTestDurationMs = item.optLong(
                    "bandwidthTestDurationMs",
                    defaults.bandwidthTestDurationMs
                ),
                bandwidthTestUrl = item.optString(
                    "bandwidthTestUrl",
                    defaults.bandwidthTestUrl
                ),
                tcpingConcurrency = item.optInt(
                    "tcpingConcurrency",
                    defaults.tcpingConcurrency
                ),
                urlTestConcurrency = item.optInt(
                    "urlTestConcurrency",
                    defaults.urlTestConcurrency
                ),
                bandwidthTestConcurrency = item.optInt(
                    "bandwidthTestConcurrency",
                    defaults.bandwidthTestConcurrency
                )
            ).normalized()
        }.getOrDefault(defaults)
    }

    internal fun encodeSpeedTestSettings(settings: SpeedTestSettings): String {
        val normalized = settings.normalized()
        return JSONObject().apply {
            put("unlockTestIds", JSONArray(normalized.unlockTestIds.sorted()))
            put("unlockTestConcurrency", normalized.unlockTestConcurrency)
            put("unlockTestRequestConcurrency", normalized.unlockTestRequestConcurrency)
            put("tcpingTimeoutMs", normalized.tcpingTimeoutMs)
            put("urlTestTimeoutMs", normalized.urlTestTimeoutMs)
            put("policyIntervalSeconds", normalized.policyIntervalSeconds)
            put("policyToleranceMs", normalized.policyToleranceMs)
            put("policyIdleSeconds", normalized.policyIdleSeconds)
            put("urlTestUrl", normalized.urlTestUrl)
            put("bandwidthTestDurationMs", normalized.bandwidthTestDurationMs)
            put("bandwidthTestUrl", normalized.bandwidthTestUrl)
            put("tcpingConcurrency", normalized.tcpingConcurrency)
            put("urlTestConcurrency", normalized.urlTestConcurrency)
            put("bandwidthTestConcurrency", normalized.bandwidthTestConcurrency)
        }.toString()
    }

    private fun canonicalUnlockTestId(id: String): String = when (id) {
        "openai" -> "chatgpt"
        else -> id
    }

    private fun SpeedTestSettings.normalized(): SpeedTestSettings = copy(
        unlockTestIds = unlockTestIds.map(::canonicalUnlockTestId).toSet().intersect(
            UnlockTestCatalog.definitions.mapTo(mutableSetOf()) { it.id }
        ),
        unlockTestConcurrency = unlockTestConcurrency.coerceIn(TestLimits.unlockTestConcurrency),
        unlockTestRequestConcurrency = unlockTestRequestConcurrency.coerceIn(TestLimits.unlockTestRequestConcurrency),
        tcpingTimeoutMs = TestLimits.tcpingTimeout.snap(tcpingTimeoutMs),
        urlTestTimeoutMs = TestLimits.urlTestTimeout.snap(urlTestTimeoutMs),
        policyIntervalSeconds = policyIntervalSeconds.coerceIn(TestLimits.policyInterval),
        policyToleranceMs = policyToleranceMs.coerceIn(TestLimits.policyTolerance),
        policyIdleSeconds = policyIdleSeconds.coerceIn(TestLimits.policyIdle).coerceAtLeast(policyIntervalSeconds.coerceIn(TestLimits.policyInterval)),
        urlTestUrl = UrlTestTargets.normalize(urlTestUrl) ?: UrlTestTargets.DEFAULT_URL,
        bandwidthTestDurationMs = TestLimits.bandwidthDuration.snap(bandwidthTestDurationMs),
        bandwidthTestUrl = BandwidthTestTargets.normalize(bandwidthTestUrl)
            ?: BandwidthTestTargets.DEFAULT_URL,
        tcpingConcurrency = tcpingConcurrency.coerceIn(TestLimits.tcpingConcurrency),
        urlTestConcurrency = urlTestConcurrency.coerceIn(TestLimits.urlTestConcurrency),
        bandwidthTestConcurrency = bandwidthTestConcurrency.coerceIn(TestLimits.bandwidthTestConcurrency)
    )
}
