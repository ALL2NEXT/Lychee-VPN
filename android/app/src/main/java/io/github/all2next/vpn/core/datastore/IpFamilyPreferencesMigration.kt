package io.github.all2next.vpn.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/** Removes the retired IP-family controls; VPN routing is always dual-stack afterward. */
internal object IpFamilyPreferencesMigration : DataMigration<Preferences> {
    private val legacyIpv6Mode = stringPreferencesKey("ipv6_routing_mode")
    private val ipv4Enabled = booleanPreferencesKey("ipv4_routing_enabled")
    private val ipv6Enabled = booleanPreferencesKey("ipv6_routing_enabled")
    private val preferredFamily = stringPreferencesKey("ip_routing_preferred_family")

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyIpv6Mode in currentData ||
            ipv4Enabled in currentData ||
            ipv6Enabled in currentData ||
            preferredFamily in currentData

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
            remove(legacyIpv6Mode)
            remove(ipv4Enabled)
            remove(ipv6Enabled)
            remove(preferredFamily)
        }

    override suspend fun cleanUp() = Unit
}
