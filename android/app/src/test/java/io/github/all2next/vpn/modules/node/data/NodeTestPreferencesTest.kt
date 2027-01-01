package io.github.all2next.vpn.modules.node.data

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class NodeTestPreferencesTest {
    @Test fun groupConnectionSettingsAndUrlTestUseOnePreferencesSnapshot() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val nodes = NodeSelectionPreferences(context, store)
        val region = io.github.all2next.vpn.shared.model.NodeGroupKey.Region("JP")
        nodes.setRegionGroupingSourceIds(setOf("subscription:a"))
        nodes.saveConnectionState(region, "node-a", automatic = false)
        nodes.saveConnectionState(region, null, automatic = true)
        NodeTestPreferences(context, store).setSpeedTestSettings(SpeedTestSettings(
            urlTestUrl = "https://test.example/check", policyIntervalSeconds = 240,
            policyToleranceMs = 70, policyIdleSeconds = 100
        ))
        val connection = nodes.connection.first()
        assertEquals(region, connection.selectedGroup)
        assertEquals("node-a", connection.manualNodeId(region))
        assertEquals(setOf(region.value), connection.automaticGroups)
        assertEquals(setOf("subscription:a"), connection.sources)
        assertEquals("https://test.example/check", connection.test.urlTestUrl)
        assertEquals(240L, connection.test.policyIntervalSeconds)
        assertEquals(240L, connection.test.policyIdleSeconds)
        assertEquals(70L, connection.test.policyToleranceMs)
    }

    @Test fun groupModesAndManualChoicesSurviveSwitchingGroups() = runBlocking {
        val store = MemoryPreferences()
        val nodes = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        val hongKong = io.github.all2next.vpn.shared.model.NodeGroupKey.Region("HK")
        val japan = io.github.all2next.vpn.shared.model.NodeGroupKey.Region("JP")
        nodes.saveConnectionState(hongKong, "node-b", automatic = false)
        nodes.saveConnectionState(japan, "node-a", automatic = true)
        val connection = nodes.connection.first()
        assertEquals(japan, connection.selectedGroup)
        assertEquals("node-b", connection.manualNodeId(hongKong))
        assertEquals("node-a", connection.manualNodeId(japan))
        assertEquals(false, connection.isAutomatic(hongKong))
        assertEquals(true, connection.isAutomatic(japan))
    }

    @Test
    fun fixedConcurrencyUsesEachStageLimit() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val prefs = NodeTestPreferences(context, store)
        prefs.setSpeedTestSettings(SpeedTestSettings.default().copy(
            tcpingConcurrency = 300, urlTestConcurrency = 200,
            bandwidthTestConcurrency = 30, unlockTestConcurrency = 0
        ))
        val saved = NodeTestPreferences(context, store).speedTestSettings.first()
        assertEquals(256, saved.tcpingConcurrency)
        assertEquals(64, saved.urlTestConcurrency)
        assertEquals(3, saved.bandwidthTestConcurrency)
        assertEquals(1, saved.unlockTestConcurrency)
    }

    @Test
    fun limitsAndStepsSurviveSaving() = runBlocking {
        val prefs = NodeTestPreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        prefs.setSpeedTestSettings(SpeedTestSettings.default().copy(
            tcpingTimeoutMs = Long.MAX_VALUE, urlTestTimeoutMs = 500,
            bandwidthTestDurationMs = 32000,
            unlockTestConcurrency = 32, unlockTestRequestConcurrency = 32,
        ))
        val saved = prefs.speedTestSettings.first()
        assertEquals(10000L, saved.tcpingTimeoutMs)
        assertEquals(1000L, saved.urlTestTimeoutMs)
        assertEquals(30000L, saved.bandwidthTestDurationMs)
        assertEquals(8, saved.unlockTestConcurrency)
        assertEquals(16, saved.unlockTestRequestConcurrency)
    }

    @Test
    fun obsoleteSelectionRulesAreIgnoredAndRemovedOnSave() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("home_speed_test_settings_json")
        store.updateData {
            it.toMutablePreferences().apply {
                this[key] = """{"bandwidthEnabled":false,"tcpingSelectionValue":35,
                    "urlTestSelectionMode":"COUNT","tcpingTimeoutMs":3200}"""
            }
        }
        val prefs = NodeTestPreferences(RuntimeEnvironment.getApplication(), store)
        val restored = prefs.speedTestSettings.first()
        assertEquals(SpeedTestSettings(tcpingTimeoutMs = 3200), restored)
        prefs.setSpeedTestSettings(restored)
        val json = store.data.first()[key]!!
        for (obsolete in listOf("Enabled", "SelectionMode", "SelectionValue")) {
            assertEquals(false, json.contains(obsolete))
        }
        assertEquals(restored, prefs.speedTestSettings.first())
    }

    @Test
    fun sharedSettingsPreferExistingHomeTimeout() = runBlocking {
        val store = MemoryPreferences()
        store.updateData {
            it.toMutablePreferences().apply {
                this[stringPreferencesKey("home_speed_test_settings_json")] =
                    """{"urlTestSelectionMode":"PERCENT","urlTestSelectionValue":50,"tcpingTimeoutMs":2000}"""
                this[stringPreferencesKey("group_manual_speed_test_settings_json")] =
                    """{"urlTestSelectionMode":"COUNT","urlTestSelectionValue":4}"""
            }
        }
        val context = RuntimeEnvironment.getApplication()
        val preferences = NodeTestPreferences(context, store)
        val home = preferences.speedTestSettings.first()
        assertEquals(2_000L, home.tcpingTimeoutMs)
        preferences.setSpeedTestSettings(home.copy(tcpingTimeoutMs = 3500L))
        val restored = NodeTestPreferences(context, store).speedTestSettings.first()
        assertEquals(3500L, restored.tcpingTimeoutMs)

        assertEquals(null, store.data.first()[stringPreferencesKey("group_manual_speed_test_settings_json")])
    }

    @Test
    fun manualOnlySettingsSurviveEditingConcurrency() = runBlocking {
        val store = MemoryPreferences()
        store.updateData {
            it.toMutablePreferences().apply {
                this[stringPreferencesKey("group_manual_speed_test_settings_json")] =
                    """{"tcpingTimeoutMs":3200}"""
            }
        }
        val preferences = NodeTestPreferences(RuntimeEnvironment.getApplication(), store)
        val shared = preferences.speedTestSettings.first()
        assertEquals(3200L, shared.tcpingTimeoutMs)
        preferences.setSpeedTestSettings(shared.copy(urlTestConcurrency = 35))
        val restored = preferences.speedTestSettings.first()
        assertEquals(3200L, restored.tcpingTimeoutMs)
        assertEquals(35, restored.urlTestConcurrency)
    }

    @Test
    fun obsoleteCleanupOptionsAreDiscardedWithoutChangingTestParameters() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("home_speed_test_settings_json")
        store.updateData {
            it.toMutablePreferences().apply {
                this[key] = """{
                    "tcpingAutoDeleteTimeoutNodes":true,
                    "urlTestAutoDeleteTimeoutNodes":true,
                    "bandwidthAutoDeleteLowSpeedNodes":true,
                    "bandwidthAutoDeleteThresholdMbps":200,
                    "tcpingTimeoutMs":3200
                }"""
            }
        }
        val preferences = NodeTestPreferences(RuntimeEnvironment.getApplication(), store)
        val restored = preferences.speedTestSettings.first()
        assertEquals(3200L, restored.tcpingTimeoutMs)
        preferences.setSpeedTestSettings(restored)
        assertEquals(false, store.data.first()[key]!!.contains("AutoDelete"))
    }

    @Test
    fun savedStageOrderIsDiscardedWithoutResettingOtherSettings() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("home_speed_test_settings_json")
        store.updateData {
            it.toMutablePreferences().apply {
                this[key] = """{"stageOrder":["LINK_TYPE","IP_QUALITY","TCPING"],"tcpingTimeoutMs":3200,"unlockTestsEnabled":true}"""
            }
        }
        val preferences = NodeTestPreferences(RuntimeEnvironment.getApplication(), store)
        val restored = preferences.speedTestSettings.first()
        assertEquals(3200L, restored.tcpingTimeoutMs)
        preferences.setSpeedTestSettings(restored)
        assertEquals(false, store.data.first()[key]!!.contains("stageOrder"))
        assertEquals(false, store.data.first()[key]!!.contains("unlockTestsEnabled"))
    }

    @Test
    fun selectedUnlockServicesPersistIndependently() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val preferences = NodeTestPreferences(context, store)
        val saved = SpeedTestSettings.default().copy(
            unlockTestIds = setOf("netflix")
        )
        preferences.setSpeedTestSettings(saved)
        val reloaded = NodeTestPreferences(context, store)
        val restored = reloaded.speedTestSettings.first()
        assertEquals(setOf("netflix"), restored.unlockTestIds)
    }
}
