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
                packetLossCount = item.optInt("packetLossCount", defaults.packetLossCount),
                packetLossIntervalMs = item.optInt("packetLossIntervalMs", defaults.packetLossIntervalMs),
                packetLossTimeoutMs = item.optInt("packetLossTimeoutMs", defaults.packetLossTimeoutMs),
                packetLossPayloadBytes = item.optInt("packetLossPayloadBytes", defaults.packetLossPayloadBytes),
                packetLossConcurrency = item.optInt("packetLossConcurrency", defaults.packetLossConcurrency),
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
                urlTestWarmupTimeoutMs = item.optLong(
                    "urlTestWarmupTimeoutMs",
                    defaults.urlTestWarmupTimeoutMs
                ),
                urlTestMeasurementTimeoutMs = item.optLong(
                    "urlTestMeasurementTimeoutMs",
                    defaults.urlTestMeasurementTimeoutMs
                ),
                urlTestUrl = item.optString("urlTestUrl", defaults.urlTestUrl),
                urlTestBackupUrl = item.optString(
                    "urlTestBackupUrl",
                    defaults.urlTestBackupUrl
                ),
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
            put("packetLossCount", normalized.packetLossCount)
            put("packetLossIntervalMs", normalized.packetLossIntervalMs)
            put("packetLossTimeoutMs", normalized.packetLossTimeoutMs)
            put("packetLossPayloadBytes", normalized.packetLossPayloadBytes)
            put("packetLossConcurrency", normalized.packetLossConcurrency)
            put("unlockTestIds", JSONArray(normalized.unlockTestIds.sorted()))
            put("unlockTestConcurrency", normalized.unlockTestConcurrency)
            put("unlockTestRequestConcurrency", normalized.unlockTestRequestConcurrency)
            put("tcpingTimeoutMs", normalized.tcpingTimeoutMs)
            put("urlTestWarmupTimeoutMs", normalized.urlTestWarmupTimeoutMs)
            put("urlTestMeasurementTimeoutMs", normalized.urlTestMeasurementTimeoutMs)
            put("urlTestUrl", normalized.urlTestUrl)
            put("urlTestBackupUrl", normalized.urlTestBackupUrl)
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
        packetLossCount = packetLossCount.coerceIn(TestLimits.packetLossCount),
        packetLossIntervalMs = TestLimits.lossInterval.snap(packetLossIntervalMs.toLong()).toInt(),
        packetLossTimeoutMs = TestLimits.lossTimeout.snap(packetLossTimeoutMs.toLong()).toInt(),
        packetLossPayloadBytes = packetLossPayloadBytes.coerceIn(TestLimits.packetLossPayloadBytes),
        packetLossConcurrency = packetLossConcurrency.coerceIn(TestLimits.packetLossConcurrency),
        unlockTestIds = unlockTestIds.map(::canonicalUnlockTestId).toSet().intersect(
            UnlockTestCatalog.definitions.mapTo(mutableSetOf()) { it.id }
        ),
        unlockTestConcurrency = unlockTestConcurrency.coerceIn(TestLimits.unlockTestConcurrency),
        unlockTestRequestConcurrency = unlockTestRequestConcurrency.coerceIn(TestLimits.unlockTestRequestConcurrency),
        tcpingTimeoutMs = TestLimits.tcpingTimeout.snap(tcpingTimeoutMs),
        urlTestWarmupTimeoutMs = TestLimits.urlWarmup.snap(urlTestWarmupTimeoutMs),
        urlTestMeasurementTimeoutMs = TestLimits.urlMeasurement.snap(urlTestMeasurementTimeoutMs),
        urlTestUrl = UrlTestTargets.normalize(urlTestUrl) ?: UrlTestTargets.DEFAULT_URL,
        urlTestBackupUrl = UrlTestTargets.normalizeOptional(urlTestBackupUrl) ?: "",
        bandwidthTestDurationMs = TestLimits.bandwidthDuration.snap(bandwidthTestDurationMs),
        bandwidthTestUrl = BandwidthTestTargets.normalize(bandwidthTestUrl)
            ?: BandwidthTestTargets.DEFAULT_URL,
        tcpingConcurrency = tcpingConcurrency.coerceIn(TestLimits.tcpingConcurrency),
        urlTestConcurrency = urlTestConcurrency.coerceIn(TestLimits.urlTestConcurrency),
        bandwidthTestConcurrency = bandwidthTestConcurrency.coerceIn(TestLimits.bandwidthTestConcurrency)
    )
}
