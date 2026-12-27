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
    @Test fun policiesUseOnePreferencesSnapshotAndMigrateCountrySelection() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val nodes = NodeSelectionPreferences(context, store)
        nodes.setSelectedNodeGroup(io.github.all2next.vpn.shared.model.NodeGroupKey.Country("HK"))
        nodes.setCountryGroupingSourceIds(setOf("subscription:a"))
        val old = store.data.first()
        val path = mapOf("proxy" to "policy-country-JP", "policy-country-JP" to "policy-country-JP-auto")
        nodes.saveSelectors(path)
        nodes.setPolicyUnfolded(setOf("proxy", "policy-country-JP"))
        NodeTestPreferences(context, store).setSpeedTestSettings(SpeedTestSettings(
            urlTestUrl = "https://test.example/check", policyIntervalSeconds = 240,
            policyToleranceMs = 70, policyIdleSeconds = 100
        ))
        assertEquals("HK", NodeSelectionPreferences.decodePolicy(old).country)
        val policy = nodes.policy.first()
        assertEquals(null, policy.country)
        assertEquals(path, policy.saved)
        assertEquals(setOf("proxy", "policy-country-JP"), policy.unfolded)
        assertEquals(setOf("subscription:a"), policy.sources)
        assertEquals("https://test.example/check", policy.test.urlTestUrl)
        assertEquals(240L, policy.test.policyIntervalSeconds)
        assertEquals(240L, policy.test.policyIdleSeconds)
        assertEquals(70L, policy.test.policyToleranceMs)
    }

    @Test fun disconnectedPolicySelectionMergesWithoutClearingOtherSelectors() = runBlocking {
        val store = MemoryPreferences()
        val nodes = NodeSelectionPreferences(RuntimeEnvironment.getApplication(), store)
        nodes.saveSelectors(mapOf("proxy" to "policy-country-HK", "policy-country-HK" to "node-b"))
        nodes.mergeSelectors(mapOf("policy-country-JP" to "node-a", "proxy" to "policy-country-JP"))
        assertEquals(
            mapOf(
                "proxy" to "policy-country-JP",
                "policy-country-HK" to "node-b",
                "policy-country-JP" to "node-a"
            ),
            nodes.policy.first().saved
        )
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
