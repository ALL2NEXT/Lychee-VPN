package io.github.all2next.vpn.modules.node.data

import android.app.Application
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.MemoryPreferences
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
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
class RegionLookupPreferencesTest {
    @Test fun defaultsToEntryGeoIpAndPersistsSelection() = runBlocking {
        val store = MemoryPreferences()
        val preferences = RegionLookupPreferences(RuntimeEnvironment.getApplication(), store)
        assertEquals(RegionLookupMethod.ENTRY_GEOIP, preferences.method.first())

        preferences.setMethod(RegionLookupMethod.NODE_NAME)

        assertEquals(RegionLookupMethod.NODE_NAME, preferences.method.first())
        assertEquals(
            RegionLookupMethod.NODE_NAME,
            RegionLookupPreferences(RuntimeEnvironment.getApplication(), store).method.first(),
        )
    }

    @Test fun obsoleteValueFallsBackToEntryGeoIp() = runBlocking {
        val store = MemoryPreferences()
        val key = stringPreferencesKey("region_lookup_method")
        store.edit { it[key] = "REMOVED_METHOD" }
        val preferences = RegionLookupPreferences(RuntimeEnvironment.getApplication(), store)

        assertEquals(RegionLookupMethod.ENTRY_GEOIP, preferences.method.first())
    }
}
