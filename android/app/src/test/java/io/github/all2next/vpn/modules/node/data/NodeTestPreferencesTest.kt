package io.github.all2next.vpn.modules.node.data

import android.app.Application
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.SpeedTestSelectionMode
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
            tcpingTimeoutMs = Long.MAX_VALUE, urlTestWarmupTimeoutMs = 500,
            urlTestMeasurementTimeoutMs = 2050, bandwidthTestDurationMs = 32000,
            packetLossCount = 5, packetLossTimeoutMs = 200, packetLossIntervalMs = 249,
            unlockTestConcurrency = 32, unlockTestRequestConcurrency = 32,
            tcpingSelectionMode = SpeedTestSelectionMode.COUNT, tcpingSelectionValue = 100000
        ))
        val saved = prefs.speedTestSettings.first()
        assertEquals(10000L, saved.tcpingTimeoutMs)
        assertEquals(1000L, saved.urlTestWarmupTimeoutMs)
        assertEquals(2100L, saved.urlTestMeasurementTimeoutMs)
        assertEquals(30000L, saved.bandwidthTestDurationMs)
        assertEquals(10, saved.packetLossCount)
        assertEquals(500, saved.packetLossTimeoutMs)
        assertEquals(200, saved.packetLossIntervalMs)
        assertEquals(8, saved.unlockTestConcurrency)
        assertEquals(16, saved.unlockTestRequestConcurrency)
        assertEquals(100000, saved.tcpingSelectionValue)
    }

    @Test
    fun packetLossSettingsAreSharedAndBounded() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val prefs = NodeTestPreferences(context, store)
        val defaults = prefs.speedTestSettings.first()
        assertEquals(true, defaults.packetLossEnabled)
        assertEquals(20, defaults.packetLossCount)
        prefs.setSpeedTestSettings(defaults.copy(
            packetLossEnabled = true, packetLossCount = 50, packetLossIntervalMs = 0,
            packetLossTimeoutMs = 1500, packetLossPayloadBytes = 0,
            packetLossSelectionMode = SpeedTestSelectionMode.PERCENT, packetLossSelectionValue = 110, packetLossConcurrency = 99
        ))
        val saved = NodeTestPreferences(context, store).speedTestSettings.first()
        assertEquals(true, saved.packetLossEnabled)
        assertEquals(50, saved.packetLossCount)
        assertEquals(100, saved.packetLossIntervalMs)
        assertEquals(1500, saved.packetLossTimeoutMs)
        assertEquals(8, saved.packetLossPayloadBytes)
        assertEquals(SpeedTestSelectionMode.PERCENT, saved.packetLossSelectionMode)
        assertEquals(100, saved.packetLossSelectionValue)
        assertEquals(32, saved.packetLossConcurrency)
    }

    @Test
    fun legacyLossThresholdIsNotUsedAsARank() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("home_speed_test_settings_json")
        store.updateData {
            it.toMutablePreferences().apply {
                this[key] = """{"packetLossMaxPercent":15,"bandwidthEnabled":false,"tcpingSelectionValue":35}"""
            }
        }
        val prefs = NodeTestPreferences(RuntimeEnvironment.getApplication(), store)
        val settings = prefs.speedTestSettings.first()
        assertEquals(SpeedTestSelectionMode.COUNT, settings.packetLossSelectionMode)
        assertEquals(3, settings.packetLossSelectionValue)
        assertEquals(false, settings.bandwidthEnabled)
        assertEquals(35, settings.tcpingSelectionValue)
        prefs.setSpeedTestSettings(settings.copy(packetLossSelectionValue = 7))
        assertEquals(7, prefs.speedTestSettings.first().packetLossSelectionValue)
        assertEquals(false, store.data.first()[key]!!.contains("packetLossMaxPercent"))
    }

    @Test
    fun sharedSettingsPreferExistingAutoProfileAndKeepRulesWhenEditingTimeout() = runBlocking {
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
        assertEquals(SpeedTestSelectionMode.PERCENT, home.urlTestSelectionMode)
        assertEquals(50, home.urlTestSelectionValue)
        assertEquals(2_000L, home.tcpingTimeoutMs)
        preferences.setSpeedTestSettings(home.copy(tcpingTimeoutMs = 3500L))
        val restored = NodeTestPreferences(context, store).speedTestSettings.first()
        assertEquals(3500L, restored.tcpingTimeoutMs)
        assertEquals(50, restored.urlTestSelectionValue)
        assertEquals(null, store.data.first()[stringPreferencesKey("group_manual_speed_test_settings_json")])
    }

    @Test
    fun manualOnlySettingsSurviveEditingAutoRules() = runBlocking {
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
        preferences.setSpeedTestSettings(shared.copy(urlTestSelectionValue = 35))
        val restored = preferences.speedTestSettings.first()
        assertEquals(3200L, restored.tcpingTimeoutMs)
        assertEquals(35, restored.urlTestSelectionValue)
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
