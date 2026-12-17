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
        assertEquals(300, saved.tcpingConcurrency)
        assertEquals(128, saved.urlTestConcurrency)
        assertEquals(3, saved.bandwidthTestConcurrency)
        assertEquals(1, saved.unlockTestConcurrency)
    }

    @Test
    fun packetLossSettingsAreSharedAndBounded() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val prefs = NodeTestPreferences(context, store)
        val defaults = prefs.speedTestSettings.first()
        assertEquals(false, defaults.packetLossEnabled)
        assertEquals(20, defaults.packetLossCount)
        prefs.setSpeedTestSettings(defaults.copy(
            packetLossEnabled = true, packetLossCount = 50, packetLossIntervalMs = 0,
            packetLossTimeoutMs = 1500, packetLossPayloadBytes = 0,
            packetLossMaxPercent = 0, packetLossConcurrency = 99
        ))
        val saved = NodeTestPreferences(context, store).speedTestSettings.first()
        assertEquals(true, saved.packetLossEnabled)
        assertEquals(50, saved.packetLossCount)
        assertEquals(100, saved.packetLossIntervalMs)
        assertEquals(1500, saved.packetLossTimeoutMs)
        assertEquals(8, saved.packetLossPayloadBytes)
        assertEquals(0, saved.packetLossMaxPercent)
        assertEquals(32, saved.packetLossConcurrency)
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
    fun obsoleteStageIsIgnoredWithoutResettingOtherSettings() = runBlocking {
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
        assertEquals(true, restored.unlockTestsEnabled)
        assertEquals("IP_QUALITY", restored.stageOrder.first().name)
        preferences.setSpeedTestSettings(restored)
        assertEquals(false, store.data.first()[key]!!.contains("LINK_TYPE"))
    }

    @Test
    fun unlockTogglePreservesSelectedServices() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val preferences = NodeTestPreferences(context, store)
        val saved = SpeedTestSettings.default().copy(
            unlockTestsEnabled = true, unlockTestIds = setOf("netflix")
        )
        preferences.setSpeedTestSettings(saved)
        val reloaded = NodeTestPreferences(context, store)
        val restored = reloaded.speedTestSettings.first()
        assertEquals(true, restored.unlockTestsEnabled)
        assertEquals(setOf("netflix"), restored.unlockTestIds)
        preferences.setSpeedTestSettings(restored.copy(unlockTestsEnabled = false))
        assertEquals(false, reloaded.speedTestSettings.first().unlockTestsEnabled)
        assertEquals(setOf("netflix"), reloaded.speedTestSettings.first().unlockTestIds)
    }
}
