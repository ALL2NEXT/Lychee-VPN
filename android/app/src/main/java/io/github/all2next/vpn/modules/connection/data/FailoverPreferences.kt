package io.github.all2next.vpn.modules.connection.data

import android.content.Context
import io.github.all2next.vpn.core.datastore.settingsDataStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.FailoverDetectionSettings
import io.github.all2next.vpn.shared.model.FailoverProbeStepSettings
import io.github.all2next.vpn.shared.model.FailoverSettings
import io.github.all2next.vpn.shared.model.FailoverTransferSettings
import io.github.all2next.vpn.shared.model.FailoverTransferStrategy
import io.github.all2next.vpn.shared.model.NodeGroupKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val FAILOVER_DETECTION_ENABLED = booleanPreferencesKey("failover_detection_enabled")
private val FAILOVER_PROBE_STEPS = stringPreferencesKey("failover_probe_steps")
private val FAILOVER_DETECTION_METHOD = stringPreferencesKey("failover_detection_method")
private val FAILOVER_PROBE_URL = stringPreferencesKey("failover_probe_url")
private val FAILOVER_PROBE_CONFIGS = stringPreferencesKey("failover_probe_configs")
private val FAILOVER_INTERVAL_SECONDS = intPreferencesKey("failover_interval_seconds")
private val FAILOVER_TIMEOUT_MS = longPreferencesKey("failover_timeout_ms")
private val FAILOVER_CONSECUTIVE_FAILURES = intPreferencesKey("failover_consecutive_failures")
private val FAILOVER_TRANSFER_STRATEGY = stringPreferencesKey("failover_transfer_target")
private val FAILOVER_TRANSFER_NODE_IDS = stringPreferencesKey("failover_transfer_node_ids")

internal class FailoverPreferences(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsDataStore)

    val failoverSettings: Flow<FailoverSettings> = store.data.map { preferences ->
        decodeFailoverSettings(preferences)
    }

    private fun decodeFailoverSettings(preferences: Preferences): FailoverSettings {
        val transferStrategy = if (preferences.contains(FAILOVER_TRANSFER_STRATEGY)) {
            decodeFailoverTransferStrategy(preferences[FAILOVER_TRANSFER_STRATEGY])
        } else {
            // 将旧版备用节点列表迁移为列表中的第一个节点。
            decodeLegacyFailoverTransferStrategy(preferences[FAILOVER_TRANSFER_NODE_IDS])
        }
        // 将旧版单地址设置迁移为第一次探测地址，其余参数使用新版本默认值。
        val legacyProbeUrl = decodeFailoverProbeUrl(preferences)
        val probeSteps = decodeFailoverProbeSteps(
            serialized = preferences[FAILOVER_PROBE_CONFIGS],
            legacyFirstProbeUrl = legacyProbeUrl
        )
        return FailoverSettings(
            detection = FailoverDetectionSettings(
                enabled = preferences[FAILOVER_DETECTION_ENABLED] ?: false,
                firstProbe = probeSteps[0],
                secondProbe = probeSteps[1],
                thirdProbe = probeSteps[2]
            ),
            transfer = FailoverTransferSettings(transferStrategy)
        )
    }

    private fun decodeFailoverProbeSteps(
        serialized: String?,
        legacyFirstProbeUrl: String
    ): List<FailoverProbeStepSettings> {
        val defaults = FailoverDetectionSettings().probeSteps
        val array = runCatching { JSONArray(serialized.orEmpty()) }.getOrNull()
        return defaults.mapIndexed { index, default ->
            val fallback = if (index == 0) default.copy(probeUrl = legacyFirstProbeUrl) else default
            val item = array?.optJSONObject(index) ?: return@mapIndexed fallback
            val probeUrl = normalizeFailoverProbeUrl(item.optString("probeUrl")) ?: fallback.probeUrl
            FailoverProbeStepSettings(
                probeUrl = probeUrl,
                intervalSeconds = item.optInt("intervalSeconds", fallback.intervalSeconds).coerceIn(
                    FailoverDetectionSettings.MIN_PROBE_INTERVAL_SECONDS,
                    FailoverDetectionSettings.MAX_PROBE_INTERVAL_SECONDS
                ),
                timeoutMs = item.optLong("timeoutMs", fallback.timeoutMs).coerceIn(
                    FailoverDetectionSettings.MIN_PROBE_TIMEOUT_MS,
                    FailoverDetectionSettings.MAX_PROBE_TIMEOUT_MS
                )
            )
        }
    }

    private fun decodeFailoverTransferStrategy(serialized: String?): FailoverTransferStrategy? {
        val json = runCatching { JSONObject(serialized.orEmpty()) }.getOrNull() ?: return null
        val id = json.optString("id").trim().takeIf(String::isNotEmpty)
        return when (json.optString("type")) {
            "NODE", "SPECIFIED_NODE" -> id?.let(FailoverTransferStrategy::SpecifiedNode)
            "GROUP", "SPECIFIED_GROUP" -> id?.let { groupId ->
                NodeGroupKey.parse(groupId)?.let { FailoverTransferStrategy.SpecifiedGroup(it.value) }
            }
            "SECOND_BEST_TEST_RESULT" -> FailoverTransferStrategy.SecondBestTestResult
            else -> null
        }
    }

    private fun decodeLegacyFailoverTransferStrategy(serialized: String?): FailoverTransferStrategy? {
        val array = runCatching { JSONArray(serialized.orEmpty()) }.getOrNull() ?: return null
        val nodeId = array.optString(0).trim().takeIf { it.isNotEmpty() && it != "null" }
            ?: return null
        return FailoverTransferStrategy.SpecifiedNode(nodeId)
    }

    private fun encodeFailoverTransferStrategy(strategy: FailoverTransferStrategy?): String =
        strategy?.let { value ->
            JSONObject().apply {
                when (value) {
                    is FailoverTransferStrategy.SpecifiedNode -> {
                        put("type", "SPECIFIED_NODE")
                        put("id", value.nodeId)
                    }
                    is FailoverTransferStrategy.SpecifiedGroup -> {
                        put("type", "SPECIFIED_GROUP")
                        put("id", value.groupId)
                    }
                    FailoverTransferStrategy.SecondBestTestResult -> {
                        put("type", "SECOND_BEST_TEST_RESULT")
                    }
                }
            }.toString()
        }.orEmpty()

    suspend fun setFailoverDetection(settings: FailoverDetectionSettings) {
        val normalizedProbeSteps = settings.probeSteps.map { step ->
            val probeUrl = normalizeFailoverProbeUrl(step.probeUrl) ?: return
            step.copy(
                probeUrl = probeUrl,
                intervalSeconds = step.intervalSeconds.coerceIn(
                    FailoverDetectionSettings.MIN_PROBE_INTERVAL_SECONDS,
                    FailoverDetectionSettings.MAX_PROBE_INTERVAL_SECONDS
                ),
                timeoutMs = step.timeoutMs.coerceIn(
                    FailoverDetectionSettings.MIN_PROBE_TIMEOUT_MS,
                    FailoverDetectionSettings.MAX_PROBE_TIMEOUT_MS
                )
            )
        }
        store.edit { preferences ->
            preferences[FAILOVER_PROBE_CONFIGS] = JSONArray().apply {
                normalizedProbeSteps.forEach { step ->
                    put(
                        JSONObject()
                            .put("probeUrl", step.probeUrl)
                            .put("intervalSeconds", step.intervalSeconds)
                            .put("timeoutMs", step.timeoutMs)
                    )
                }
            }.toString()
            // 保留首项旧键，便于旧版本回退时继续读取探测地址。
            preferences[FAILOVER_PROBE_URL] = normalizedProbeSteps.first().probeUrl
            preferences.remove(FAILOVER_PROBE_STEPS)
            // 同步首项参数和三次失败阈值，兼容旧版本读取。
            preferences[FAILOVER_DETECTION_METHOD] = "HTTPS_PROBE"
            preferences[FAILOVER_CONSECUTIVE_FAILURES] =
                FailoverDetectionSettings.CONSECUTIVE_FAILURE_THRESHOLD
            preferences[FAILOVER_INTERVAL_SECONDS] = normalizedProbeSteps.first().intervalSeconds
            preferences[FAILOVER_TIMEOUT_MS] = normalizedProbeSteps.first().timeoutMs
        }
    }

    private fun decodeFailoverProbeUrl(preferences: Preferences): String {
        val array = runCatching { JSONArray(preferences[FAILOVER_PROBE_STEPS].orEmpty()) }
            .getOrNull()
        if (array != null) {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                if (item.optString("method") != "HTTPS_PROBE") continue
                normalizeFailoverProbeUrl(item.optString("probeUrl"))?.let { return it }
            }
        }
        return normalizeFailoverProbeUrl(preferences[FAILOVER_PROBE_URL])
            ?: FailoverDetectionSettings.DEFAULT_FIRST_PROBE_URL
    }

    suspend fun setFailoverDetectionEnabled(enabled: Boolean) {
        store.edit { preferences -> preferences[FAILOVER_DETECTION_ENABLED] = enabled }
    }

    suspend fun setFailoverTransferStrategy(strategy: FailoverTransferStrategy?) {
        val normalizedStrategy = when (strategy) {
            is FailoverTransferStrategy.SpecifiedNode -> strategy.nodeId.trim()
                .takeIf(String::isNotEmpty)
                ?.let(FailoverTransferStrategy::SpecifiedNode)
            is FailoverTransferStrategy.SpecifiedGroup -> NodeGroupKey.parse(strategy.groupId)
                ?.let { FailoverTransferStrategy.SpecifiedGroup(it.value) }
            FailoverTransferStrategy.SecondBestTestResult -> strategy
            null -> null
        }
        val legacyNodeIds = JSONArray().apply {
            (normalizedStrategy as? FailoverTransferStrategy.SpecifiedNode)?.nodeId?.let { put(it) }
        }.toString()
        store.edit { preferences ->
            // 空字符串表示用户明确清除了策略，避免重新读取旧版节点列表。
            preferences[FAILOVER_TRANSFER_STRATEGY] = encodeFailoverTransferStrategy(normalizedStrategy)
            // 保留指定线路时的旧版读取兼容；其他策略无法映射到旧版节点列表。
            preferences[FAILOVER_TRANSFER_NODE_IDS] = legacyNodeIds
        }
    }

    private fun normalizeFailoverProbeUrl(value: String?): String? = runCatching {
        val uri = java.net.URI(value?.trim().orEmpty())
        value?.trim()?.takeIf {
            uri.scheme?.equals("https", ignoreCase = true) == true && !uri.host.isNullOrBlank()
        }
    }.getOrNull()
}
