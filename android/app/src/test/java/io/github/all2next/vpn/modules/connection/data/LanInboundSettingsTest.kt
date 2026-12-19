package io.github.all2next.vpn.modules.connection.data

import android.app.Application
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.core.engine.EnginePreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.flow
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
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
class LanInboundSettingsTest {
    @Test
    fun vpnInboundDefaultsToHevAndPersistsEachCoreIndependently() = runBlocking {
        val store = MemoryPreferences()
        val repository = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        val engine = EnginePreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(VpnInboundSettings(), repository.getVpnRuntimeSettings().vpnInboundSettings)
        engine.setVpnInboundMode(ProxyCore.SING_BOX, VpnInboundMode.SING_TUN)
        assertEquals(
            VpnInboundMode.HEV,
            repository.getVpnRuntimeSettings().vpnInboundSettings.modeFor(ProxyCore.XRAY)
        )
        engine.setVpnInboundMode(ProxyCore.XRAY, VpnInboundMode.XRAY_TUN)
        val reloaded = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        val expected = VpnInboundSettings(VpnInboundMode.SING_TUN, VpnInboundMode.XRAY_TUN)
        assertEquals(expected, EnginePreferences(RuntimeEnvironment.getApplication(), store).vpnInboundSettings.first())
        assertEquals(expected, reloaded.getVpnRuntimeSettings().vpnInboundSettings)
    }

    @Test
    fun retiredSingBoxStacksKeepNativeTunWithoutChangingXray() {
        val engine = EnginePreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        listOf("SING_BOX_SYSTEM", "SING_BOX_MIXED", "SING_BOX_GVISOR").forEach { oldMode ->
            val snapshot = preferencesOf(stringPreferencesKey("sing_box_vpn_inbound_mode") to oldMode)
            assertEquals(VpnInboundSettings(singBox = VpnInboundMode.SING_TUN), engine.decodeVpnInboundSettings(snapshot))
        }
    }

    @Test
    fun legacyCoreTunMapsToNativeModesForBothCores() = runBlocking {
        val store = MemoryPreferences()
        store.updateData { it.toMutablePreferences().apply {
            this[stringPreferencesKey("vpn_inbound_mode")] = "CORE_TUN"
        } }
        val repository = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        val engine = EnginePreferences(RuntimeEnvironment.getApplication(), store)
        val migrated = VpnInboundSettings(VpnInboundMode.SING_TUN, VpnInboundMode.XRAY_TUN)
        assertEquals(migrated, repository.getVpnRuntimeSettings().vpnInboundSettings)

        engine.setVpnInboundMode(ProxyCore.XRAY, VpnInboundMode.HEV)
        val reloaded = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(migrated.copy(xray = VpnInboundMode.HEV), EnginePreferences(RuntimeEnvironment.getApplication(), store).vpnInboundSettings.first())
    }

    @Test
    fun legacySharedModeIsPreservedWhenPhoneModeChanges() = runBlocking {
        val store = MemoryPreferences()
        store.updateData { it.toMutablePreferences().apply {
            this[stringPreferencesKey("proxy_mode")] = ProxyMode.GLOBAL.name
        } }
        val repository = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(ProxyMode.GLOBAL, repository.lanInboundSettings.first().proxyMode)

        repository.setProxyMode(ProxyMode.SMART)
        val reloaded = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(ProxyMode.SMART, reloaded.proxyMode.first())
        assertEquals(ProxyMode.GLOBAL, reloaded.lanInboundSettings.first().proxyMode)
        assertEquals(ProxyMode.GLOBAL, reloaded.getVpnRuntimeSettings().lanInbound.proxyMode)
    }

    @Test
    fun lanModePersistsIndependentlyAcrossOtherSettingChanges() = runBlocking {
        val store = MemoryPreferences()
        val repository = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        repository.setLanInboundProxyMode(ProxyMode.GLOBAL)
        repository.setLanInboundEnabled(true)
        repository.setLanInboundDetails(12345, "shared", "secret")
        repository.setProxyMode(ProxyMode.GLOBAL)
        repository.setProxyMode(ProxyMode.SMART)

        val reloaded = ConnectionPreferences(RuntimeEnvironment.getApplication(), store)
        val lan = reloaded.lanInboundSettings.first()
        assertEquals(ProxyMode.SMART, reloaded.proxyMode.first())
        assertEquals(ProxyMode.GLOBAL, lan.proxyMode)
        assertEquals(true, lan.enabled)
        assertEquals(12345, lan.port)
        assertEquals("shared", lan.username)
        assertEquals("secret", lan.password)
    }

    @Test
    fun newInstallKeepsLanSmartWhenPhoneSwitchesToGlobal() = runBlocking {
        val repository = ConnectionPreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        repository.setProxyMode(ProxyMode.GLOBAL)
        assertEquals(ProxyMode.SMART, repository.lanInboundSettings.first().proxyMode)
        repository.setLanInboundProxyMode(ProxyMode.GLOBAL)
        assertEquals(ProxyMode.GLOBAL, repository.proxyMode.first())
        assertEquals(ProxyMode.GLOBAL, repository.lanInboundSettings.first().proxyMode)
    }

    @Test
    fun vpnLaunchDecodesConnectionRoutingAndEngineFromOneSnapshot() = runBlocking {
        val snapshot = preferencesOf(
            stringPreferencesKey("proxy_mode") to "GLOBAL",
            stringPreferencesKey("dns_remote") to "1.1.1.1",
            stringSetPreferencesKey("global_per_app_proxy_packages") to setOf("example.app"),
            stringPreferencesKey("xray_vpn_inbound_mode") to "XRAY_TUN"
        )
        var reads = 0
        val store = object : DataStore<Preferences> {
            override val data = flow {
                reads++
                check(reads == 1)
                emit(snapshot)
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("Unexpected write while reading a VPN launch snapshot")
        }

        val runtime = ConnectionPreferences(RuntimeEnvironment.getApplication(), store).getVpnRuntimeSettings()
        assertEquals(1, reads)
        assertEquals(ProxyMode.GLOBAL, runtime.proxyMode)
        assertEquals("1.1.1.1", runtime.dnsSettings.remoteDns)
        assertEquals(setOf("example.app"), runtime.perAppInboundSettings.selectedPackages)
        assertEquals(VpnInboundMode.XRAY_TUN, runtime.vpnInboundSettings.modeFor(ProxyCore.XRAY))
    }
}
