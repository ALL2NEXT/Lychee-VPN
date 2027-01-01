package io.github.all2next.vpn.modules.routing.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.core.datastore.PER_APP_INBOUND_ENABLED
import io.github.all2next.vpn.core.datastore.PER_APP_INBOUND_BYPASS_MODE
import io.github.all2next.vpn.core.datastore.PER_APP_INBOUND_PACKAGES
import kotlinx.coroutines.flow.map

internal class RoutingProfilePreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    val perAppInboundSettings = store.data.map(::decodePerAppInboundSettings)

    suspend fun setPerAppInboundSettings(settings: PerAppInboundSettings) {
        store.edit { preferences ->
            preferences[PER_APP_INBOUND_ENABLED] = settings.enabled
            preferences[PER_APP_INBOUND_BYPASS_MODE] = settings.bypassMode
            val cleanPackages = settings.selectedPackages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            if (cleanPackages.isEmpty()) {
                preferences.remove(PER_APP_INBOUND_PACKAGES)
            } else {
                preferences[PER_APP_INBOUND_PACKAGES] = cleanPackages
            }
        }
    }

    fun decodePerAppInboundSettings(preferences: Preferences) = PerAppInboundSettings(
        enabled = preferences[PER_APP_INBOUND_ENABLED] ?: false,
        bypassMode = preferences[PER_APP_INBOUND_BYPASS_MODE] ?: false,
        selectedPackages = preferences[PER_APP_INBOUND_PACKAGES].orEmpty()
    )
}
