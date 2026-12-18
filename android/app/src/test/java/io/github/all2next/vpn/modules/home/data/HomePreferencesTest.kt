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
    @Test fun independentAddressOptionsSurviveReload() = runBlocking {
        val store = MemoryPreferences()
        val app = RuntimeEnvironment.getApplication()
        val defaults = IpAddressTestSettings()
        val settings = defaults.copy(
            probeOrder = IpAddressProbeSource.entries.reversed(),
            entry = defaults.entry.copy(
                region = false, preferIpv6 = true,
            ),
            exit = defaults.exit.copy(
                asn = false,
            )
        )
        HomePreferences(app, store).setIpAddressTestSettings(settings)
        assertEquals(settings, HomePreferences(app, store).ipAddressTestSettings.first())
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
        assertEquals(false, saved.entry.region)
        assertEquals(false, saved.entry.asn)
        assertEquals(true, saved.entry.preferIpv6)
        assertEquals(true, saved.exit.region && saved.exit.asn)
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
