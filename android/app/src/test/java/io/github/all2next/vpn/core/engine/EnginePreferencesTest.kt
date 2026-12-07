package io.github.all2next.vpn.core.engine

import android.app.Application
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class EnginePreferencesTest {
    @Test
    fun missingSelectionDefaultsDualCoreProtocolsToAuto() {
        val engine = EnginePreferences(RuntimeEnvironment.getApplication())
        val settings = engine.decodeProtocolCoreSettings(preferencesOf())

        assertEquals(CoreSelectionMode.AUTO, settings.selectionModeFor(NodeType.VLESS))
        assertEquals(CoreSelectionMode.AUTO, settings.selectionModeFor(NodeType.TROJAN))
        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.MASQUE))
    }

    @Test
    fun legacyManualValuesRemainReadableAndAutoCanBePersisted() = runBlocking {
        val key = stringSetPreferencesKey("protocol_core_assignments")
        val snapshot = preferencesOf(
            key to setOf("vless=XRAY", "trojan=SING_BOX")
        )
        val engine = EnginePreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        val settings = engine.decodeProtocolCoreSettings(snapshot)

        assertEquals(CoreSelectionMode.XRAY, settings.selectionModeFor(NodeType.VLESS))
        assertEquals(CoreSelectionMode.SING_BOX, settings.selectionModeFor(NodeType.TROJAN))

        engine.setProtocolCore(NodeType.VLESS, CoreSelectionMode.AUTO)
        assertEquals(
            CoreSelectionMode.AUTO,
            engine.protocolCoreSettings.first().selectionModeFor(NodeType.VLESS)
        )
    }
}
