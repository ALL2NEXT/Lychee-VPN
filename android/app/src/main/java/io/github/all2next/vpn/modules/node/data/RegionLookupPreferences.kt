package io.github.all2next.vpn.modules.node.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class RegionLookupPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore,
) {
    companion object {
        private val REGION_LOOKUP_METHOD = stringPreferencesKey("region_lookup_method")

        fun decode(preferences: Preferences): RegionLookupMethod =
            RegionLookupMethod.entries.firstOrNull {
                it.name == preferences[REGION_LOOKUP_METHOD]
            } ?: RegionLookupMethod.DEFAULT
    }

    val method: Flow<RegionLookupMethod> = store.data.map(::decode)

    suspend fun setMethod(method: RegionLookupMethod) {
        store.edit { preferences ->
            preferences[REGION_LOOKUP_METHOD] = method.name
        }
    }
}
