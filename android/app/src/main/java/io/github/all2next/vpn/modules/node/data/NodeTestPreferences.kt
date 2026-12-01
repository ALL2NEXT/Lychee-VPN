package io.github.all2next.vpn.modules.node.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.BandwidthTestTargets
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.modules.node.api.NodeTestResultDisplaySelection
import io.github.all2next.vpn.shared.model.SpeedTestSettings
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
        internal val HOME_SPEED_TEST_SETTINGS_JSON = stringPreferencesKey("home_speed_test_settings_json")
        internal val GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON =
            stringPreferencesKey("group_manual_speed_test_settings_json")
    }

    val homeSpeedTestSettings: Flow<SpeedTestSettings> = store.data.map { preferences ->
        SpeedTestSettingsCodec.decodeSpeedTestSettings(
            preferences = preferences,
            settingsKey = HOME_SPEED_TEST_SETTINGS_JSON
        )
    }

    val groupManualSpeedTestSettings: Flow<SpeedTestSettings> = store.data.map { preferences ->
        SpeedTestSettingsCodec.decodeSpeedTestSettings(
            preferences = preferences,
            settingsKey = GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON
        )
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

    suspend fun setHomeSpeedTestSettings(settings: SpeedTestSettings) {
        store.edit { preferences ->
            preferences[HOME_SPEED_TEST_SETTINGS_JSON] = SpeedTestSettingsCodec.encodeSpeedTestSettings(settings)
        }
    }

    suspend fun setGroupManualSpeedTestSettings(settings: SpeedTestSettings) {
        store.edit { preferences ->
            preferences[GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON] = SpeedTestSettingsCodec.encodeSpeedTestSettings(settings)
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
        (preferences[TCPING_TEST_TIMEOUT_MS] ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_TEST_TIMEOUT).coerceAtLeast(500L)
    }

    suspend fun setTcpingTestTimeoutMs(value: Long) {
        store.edit { preferences ->
            preferences[TCPING_TEST_TIMEOUT_MS] = value.coerceAtLeast(500L)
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
        (preferences[SPEED_TEST_DURATION_MS]
            ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.AUTO_TEST_BANDWIDTH_DURATION_MS)
            .coerceAtLeast(1_000L)
    }

    suspend fun setSpeedTestDurationMs(value: Long) {
        store.edit { preferences ->
            preferences[SPEED_TEST_DURATION_MS] = value.coerceAtLeast(1_000L)
        }
    }

    val tcpingConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[TCPING_CONCURRENCY] ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.TCPING_CONCURRENCY).coerceIn(1, 128)
    }

    suspend fun setTcpingConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[TCPING_CONCURRENCY] = value.coerceIn(1, 128)
        }
    }

    val bandwidthTestConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[BANDWIDTH_TEST_CONCURRENCY]
            ?: io.github.all2next.vpn.core.platform.configuration.AppConfig.BANDWIDTH_TEST_CONCURRENCY).coerceIn(1, 3)
    }

    suspend fun setBandwidthTestConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[BANDWIDTH_TEST_CONCURRENCY] = value.coerceIn(1, 3)
        }
    }
}
