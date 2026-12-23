package io.github.all2next.vpn.modules.node.data

import io.github.all2next.vpn.shared.model.snap
import io.github.all2next.vpn.shared.model.TestLimits
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.modules.node.api.NodeTestResultDisplaySelection
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import io.github.all2next.vpn.shared.model.PreferredConnectionLimits
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class NodeTestPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val NODE_LIST_TEST_RESULT_STAGE = stringPreferencesKey("node_list_test_result_stage")
        private val NODE_LIST_TEST_RUN_STARTED_AT = longPreferencesKey("node_list_test_run_started_at")
        private val NODE_LIST_TEST_RESULT_NODE_IDS =
            stringSetPreferencesKey("node_list_test_result_node_ids")
        private val TCPING_TEST_TIMEOUT_MS = longPreferencesKey("tcping_test_timeout_ms")
        internal val SPEED_TEST_DOWNLOAD_URL = stringPreferencesKey("speed_test_download_url")
        private val SPEED_TEST_DURATION_MS = longPreferencesKey("speed_test_duration_ms")
        private val TCPING_CONCURRENCY = intPreferencesKey("tcping_concurrency")
        private val BANDWIDTH_TEST_CONCURRENCY = intPreferencesKey("bandwidth_test_concurrency")
        private val SPEED_TEST_SETTINGS_JSON = stringPreferencesKey("home_speed_test_settings_json")
        private val LEGACY_MANUAL_SETTINGS =
            stringPreferencesKey("group_manual_speed_test_settings_json")
        private val LEGACY_QUALIFIED_MINIMUM_BANDWIDTH = intPreferencesKey("preferred_minimum_bandwidth_mbps")
        private val LEGACY_QUALIFIED_LATENCY_FACTOR = intPreferencesKey("preferred_latency_factor_percent")
        private val LEGACY_QUALIFIED_LATENCY_MARGIN = intPreferencesKey("preferred_latency_margin_ms")
        private val PREFERRED_TCPING_WEIGHT = intPreferencesKey("preferred_tcping_weight")
        private val PREFERRED_204_WEIGHT = intPreferencesKey("preferred_204_weight")
        private val LEGACY_PREFERRED_LATENCY_WEIGHT = intPreferencesKey("preferred_latency_weight")
        private val PREFERRED_BANDWIDTH_WEIGHT = intPreferencesKey("preferred_bandwidth_weight")
    }

    val speedTestSettings: Flow<SpeedTestSettings> = store.data.map { preferences ->
        // 沿用优选配置的存储键。仅设置过手动测试时，首次保存前读取原手动配置。
        val key = if (SPEED_TEST_SETTINGS_JSON in preferences) SPEED_TEST_SETTINGS_JSON else LEGACY_MANUAL_SETTINGS
        SpeedTestSettingsCodec.decodeSpeedTestSettings(preferences, key)
    }

    val preferredConnectionSettings: Flow<PreferredConnectionSettings> = store.data.map { preferences ->
        val defaults = PreferredConnectionSettings.default()
        val legacyLatencyWeight = preferences[LEGACY_PREFERRED_LATENCY_WEIGHT]
            ?.coerceIn(PreferredConnectionLimits.weight)
        val legacyTcpingWeight = legacyLatencyWeight?.let { (it / 2).coerceAtLeast(1) }
        val legacyUrlTestWeight = legacyLatencyWeight?.let {
            (it - (legacyTcpingWeight ?: 0)).coerceAtLeast(1)
        }
        PreferredConnectionSettings(
            tcpingWeight = (preferences[PREFERRED_TCPING_WEIGHT] ?: legacyTcpingWeight ?: defaults.tcpingWeight)
                .coerceIn(PreferredConnectionLimits.weight),
            urlTestWeight = (preferences[PREFERRED_204_WEIGHT] ?: legacyUrlTestWeight ?: defaults.urlTestWeight)
                .coerceIn(PreferredConnectionLimits.weight),
            bandwidthWeight = (preferences[PREFERRED_BANDWIDTH_WEIGHT] ?: defaults.bandwidthWeight)
                .coerceIn(PreferredConnectionLimits.weight)
        )
    }

    suspend fun setPreferredConnectionSettings(settings: PreferredConnectionSettings) {
        store.edit { preferences ->
            preferences[PREFERRED_TCPING_WEIGHT] =
                settings.tcpingWeight.coerceIn(PreferredConnectionLimits.weight)
            preferences[PREFERRED_204_WEIGHT] =
                settings.urlTestWeight.coerceIn(PreferredConnectionLimits.weight)
            preferences[PREFERRED_BANDWIDTH_WEIGHT] =
                settings.bandwidthWeight.coerceIn(PreferredConnectionLimits.weight)
            preferences.remove(LEGACY_QUALIFIED_MINIMUM_BANDWIDTH)
            preferences.remove(LEGACY_QUALIFIED_LATENCY_FACTOR)
            preferences.remove(LEGACY_QUALIFIED_LATENCY_MARGIN)
            preferences.remove(LEGACY_PREFERRED_LATENCY_WEIGHT)
        }
    }

    /** Removes obsolete qualified-connection values and migrates its shared latency weight. */
    suspend fun migrateObsoletePreferredConnectionSettings() {
        store.edit { preferences ->
            val legacyLatencyWeight = preferences[LEGACY_PREFERRED_LATENCY_WEIGHT]
                ?.coerceIn(PreferredConnectionLimits.weight)
            if (legacyLatencyWeight != null) {
                val tcpingWeight = (legacyLatencyWeight / 2).coerceAtLeast(1)
                val urlTestWeight = (legacyLatencyWeight - tcpingWeight).coerceAtLeast(1)
                if (PREFERRED_TCPING_WEIGHT !in preferences) preferences[PREFERRED_TCPING_WEIGHT] = tcpingWeight
                if (PREFERRED_204_WEIGHT !in preferences) preferences[PREFERRED_204_WEIGHT] = urlTestWeight
            }
            preferences.remove(LEGACY_PREFERRED_LATENCY_WEIGHT)
            preferences.remove(LEGACY_QUALIFIED_MINIMUM_BANDWIDTH)
            preferences.remove(LEGACY_QUALIFIED_LATENCY_FACTOR)
            preferences.remove(LEGACY_QUALIFIED_LATENCY_MARGIN)
        }
    }

    /** 节点列表当前展示的测试项和本轮起始时间，进程重启后仍可恢复。 */
    val nodeTestResultDisplaySelection: Flow<NodeTestResultDisplaySelection> =
        store.data.map { preferences ->
            val stage = runCatching {
                ManualGroupTestStage.valueOf(
                    preferences[NODE_LIST_TEST_RESULT_STAGE].orEmpty()
                )
            }.getOrDefault(ManualGroupTestStage.TCPING)
            NodeTestResultDisplaySelection(
                stage = stage,
                runStartedAt = preferences[NODE_LIST_TEST_RUN_STARTED_AT] ?: 0L,
                testedNodeIds = preferences[NODE_LIST_TEST_RESULT_NODE_IDS] ?: emptySet()
            )
        }

    suspend fun setSpeedTestSettings(settings: SpeedTestSettings) {
        store.edit { preferences ->
            preferences[SPEED_TEST_SETTINGS_JSON] = SpeedTestSettingsCodec.encodeSpeedTestSettings(settings)
            preferences.remove(LEGACY_MANUAL_SETTINGS)
        }
    }

    suspend fun setNodeTestResultDisplaySelection(
        selection: NodeTestResultDisplaySelection
    ) {
        store.edit { preferences ->
            preferences[NODE_LIST_TEST_RESULT_STAGE] = selection.stage.name
            preferences[NODE_LIST_TEST_RUN_STARTED_AT] = selection.runStartedAt
            preferences[NODE_LIST_TEST_RESULT_NODE_IDS] = selection.testedNodeIds
        }
    }

    val tcpingTestTimeoutMs: Flow<Long> = store.data.map { preferences ->
        TestLimits.tcpingTimeout.snap(preferences[TCPING_TEST_TIMEOUT_MS] ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_TEST_TIMEOUT)
    }

    suspend fun setTcpingTestTimeoutMs(value: Long) {
        store.edit { preferences ->
            preferences[TCPING_TEST_TIMEOUT_MS] = TestLimits.tcpingTimeout.snap(value)
        }
    }

    val speedTestDownloadUrl: Flow<String> = store.data.map { preferences ->
        BandwidthTestTargets.normalize(preferences[SPEED_TEST_DOWNLOAD_URL])
            ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.SPEED_TEST_DOWNLOAD_URL
    }

    suspend fun setSpeedTestDownloadUrl(value: String) {
        val normalized = BandwidthTestTargets.normalize(value) ?: return
        store.edit { preferences ->
            preferences[SPEED_TEST_DOWNLOAD_URL] = normalized
        }
    }

    val speedTestDurationMs: Flow<Long> = store.data.map { preferences ->
        TestLimits.bandwidthDuration.snap(preferences[SPEED_TEST_DURATION_MS]
            ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.AUTO_TEST_BANDWIDTH_DURATION_MS)
    }

    suspend fun setSpeedTestDurationMs(value: Long) {
        store.edit { preferences ->
            preferences[SPEED_TEST_DURATION_MS] = TestLimits.bandwidthDuration.snap(value)
        }
    }

    val tcpingConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[TCPING_CONCURRENCY] ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_CONCURRENCY).coerceIn(TestLimits.tcpingConcurrency)
    }

    suspend fun setTcpingConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[TCPING_CONCURRENCY] = value.coerceIn(TestLimits.tcpingConcurrency)
        }
    }

    val bandwidthTestConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[BANDWIDTH_TEST_CONCURRENCY]
            ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.BANDWIDTH_TEST_CONCURRENCY).coerceIn(TestLimits.bandwidthTestConcurrency)
    }

    suspend fun setBandwidthTestConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[BANDWIDTH_TEST_CONCURRENCY] = value.coerceIn(TestLimits.bandwidthTestConcurrency)
        }
    }
}
