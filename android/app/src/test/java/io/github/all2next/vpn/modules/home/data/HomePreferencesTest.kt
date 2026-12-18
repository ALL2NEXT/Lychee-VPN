package io.github.all2next.vpn.modules.home.data

import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import android.app.Application
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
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
class HomePreferencesTest {
    @Test fun sharedDisplayOptionsSurviveReload() = runBlocking {
        val store = MemoryPreferences()
        val app = RuntimeEnvironment.getApplication()
        val defaults = IpAddressTestSettings()
        val settings = defaults.copy(
            probeOrder = IpAddressProbeSource.entries.reversed(),
            ipWhoIsEnabled = false, preferIpv6 = true, enabledProbeSources = emptySet()
        )
        HomePreferences(app, store).setIpAddressTestSettings(settings)
        assertEquals(settings, HomePreferences(app, store).ipAddressTestSettings.first())
    }

    @Test fun serviceSwitchesAreIndependent() = runBlocking {
        val prefs = HomePreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        val onlyLark = IpAddressTestSettings(enabledProbeSources = setOf(IpAddressProbeSource.IPLARK),
            ipWhoIsEnabled = false)
        prefs.setIpAddressTestSettings(onlyLark)
        assertEquals(onlyLark, prefs.ipAddressTestSettings.first())
        val noProbes = onlyLark.withProbeSourceEnabled(IpAddressProbeSource.IPLARK, false)
        prefs.setIpAddressTestSettings(noProbes.copy(ipWhoIsEnabled = true))
        val restored = prefs.ipAddressTestSettings.first()
        assertEquals(emptySet<IpAddressProbeSource>(), restored.enabledProbeSources)
        assertEquals(true, restored.ipWhoIsEnabled)
    }

    @Test fun migratesRemoteSwitchesAndKeepsProbeOptions() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("ip_address_test_settings_json")
        store.edit {
            it[key] = """{"ipv4Enabled":false,"timeoutSeconds":11,
                "probeOrder":["IPLARK","IPIFY"],"enabledProbeSources":["IPLARK"],
                "entry":{"regionSources":["LOCAL"],"asnRemote":false,"preferIpv6":true},
                "exit":{"regionSources":["LOCAL","REMOTE"],"asn":true,"cdn":true}}"""
        }
        val prefs = HomePreferences(RuntimeEnvironment.getApplication(), store)
        val saved = prefs.ipAddressTestSettings.first()
        assertEquals(false, saved.ipWhoIsEnabled)
        assertEquals(true, saved.preferIpv6)
        assertEquals(false, saved.ipv4Enabled)
        assertEquals(11, saved.timeoutSeconds)
        assertEquals(IpAddressProbeSource.IPLARK, saved.probeOrder.first())
        assertEquals(setOf(IpAddressProbeSource.IPLARK), saved.enabledProbeSources)
        prefs.setIpAddressTestSettings(saved)
        val json = store.data.first()[key]!!
        assertEquals(false, listOf("cdn", "regionSources", "asnRemote").any { it in json })
        assertEquals(saved, prefs.ipAddressTestSettings.first())
    }
}
