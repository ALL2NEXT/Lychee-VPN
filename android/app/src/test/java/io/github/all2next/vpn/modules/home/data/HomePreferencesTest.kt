package io.github.all2next.vpn.modules.home.data

import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.AsnSource
import android.app.Application
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.shared.model.RegionSource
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
                regionSources = RegionSource.entries.toSet(), preferIpv6 = true,
                regionOrder = listOf(RegionSource.REMOTE, RegionSource.NAME, RegionSource.LOCAL), cdnFirst = false, cdnBrand = false
            ),
            exit = defaults.exit.copy(
                regionOrder = listOf(RegionSource.LOCAL, RegionSource.NAME, RegionSource.REMOTE), asnLocal = false,
                asnOrder = AsnSource.entries.reversed(), regionSources = emptySet(),
                cloudRanges = false, asnRemote = false
            )
        )
        HomePreferences(app, store).setIpAddressTestSettings(settings)
        assertEquals(settings, HomePreferences(app, store).ipAddressTestSettings.first())
    }
}
