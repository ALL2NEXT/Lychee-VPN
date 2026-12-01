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
    fun loadingSavedHomeTestDefaultsPreservesTheManualTestProfile() = runBlocking {
        val store = MemoryPreferences()
        store.updateData {
            it.toMutablePreferences().apply {
                this[stringPreferencesKey("home_speed_test_settings_json")] =
                    """{"urlTestSelectionMode":"PERCENT","urlTestSelectionValue":50,"tcpingTimeoutMs":2000}"""
                this[stringPreferencesKey("group_manual_speed_test_settings_json")] =
                    """{"urlTestSelectionMode":"COUNT","urlTestSelectionValue":4,"linkTypeTestEnabled":false}"""
            }
        }
        val context = RuntimeEnvironment.getApplication()
        val preferences = NodeTestPreferences(context, store)
        val home = preferences.homeSpeedTestSettings.first()
        assertEquals(SpeedTestSelectionMode.PERCENT, home.urlTestSelectionMode)
        assertEquals(50, home.urlTestSelectionValue)
        assertEquals(2_000L, home.tcpingTimeoutMs)
        val manual = preferences.groupManualSpeedTestSettings.first()
        assertEquals(4, manual.urlTestSelectionValue)

        preferences.setHomeSpeedTestSettings(home.copy(urlTestSelectionValue = 30))
        val reloaded = NodeTestPreferences(context, store)
        assertEquals(30, reloaded.homeSpeedTestSettings.first().urlTestSelectionValue)
        assertEquals(manual, reloaded.groupManualSpeedTestSettings.first())
    }

    @Test
    fun linkTypeToggleSurvivesReloadWithoutChangingUnlockTests() = runBlocking {
        val store = MemoryPreferences()
        val context = RuntimeEnvironment.getApplication()
        val preferences = NodeTestPreferences(context, store)
        val saved = SpeedTestSettings.default().copy(
            linkTypeTestEnabled = true, unlockTestsEnabled = true, unlockTestIds = setOf("netflix")
        )
        preferences.setHomeSpeedTestSettings(saved)
        val reloaded = NodeTestPreferences(context, store)
        val restored = reloaded.homeSpeedTestSettings.first()
        assertEquals(true, restored.linkTypeTestEnabled)
        assertEquals(true, restored.unlockTestsEnabled)
        assertEquals(setOf("netflix"), restored.unlockTestIds)
        preferences.setHomeSpeedTestSettings(restored.copy(linkTypeTestEnabled = false))
        assertEquals(false, reloaded.homeSpeedTestSettings.first().linkTypeTestEnabled)
        assertEquals(setOf("netflix"), reloaded.homeSpeedTestSettings.first().unlockTestIds)
    }
}
