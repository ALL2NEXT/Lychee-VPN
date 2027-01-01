package io.github.all2next.vpn.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore

internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { listOf(ConnectionPreferencesMigration, RoutingMigration, IpFamilyPreferencesMigration) }
)
