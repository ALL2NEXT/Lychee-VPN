package io.github.all2next.vpn.core.datastore

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.all2next.vpn.core.platform.vpn.vpnTunnelSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpFamilyPreferencesMigrationTest {
    private val migration = IpFamilyPreferencesMigration
    private val legacyIpv6Mode = stringPreferencesKey("ipv6_routing_mode")
    private val ipv4Enabled = booleanPreferencesKey("ipv4_routing_enabled")
    private val ipv6Enabled = booleanPreferencesKey("ipv6_routing_enabled")
    private val preferredFamily = stringPreferencesKey("ip_routing_preferred_family")
    private val dnsRemote = stringPreferencesKey("dns_remote")

    @Test
    fun upgradeRemovesRetiredFamilySettingsAndRestoresDualStackTunnel() = runBlocking {
        val before = preferencesOf(
            legacyIpv6Mode to "DISABLED",
            ipv4Enabled to true,
            ipv6Enabled to false,
            preferredFamily to "IPV4",
            dnsRemote to "https://dns.example/dns-query"
        )
        assertTrue(migration.shouldMigrate(before))

        val after = migration.migrate(before)

        assertFalse(migration.shouldMigrate(after))
        assertNull(after[legacyIpv6Mode])
        assertNull(after[ipv4Enabled])
        assertNull(after[ipv6Enabled])
        assertNull(after[preferredFamily])
        assertTrue(after[dnsRemote] == "https://dns.example/dns-query")
        assertEquals(
            listOf("0.0.0.0/0", "::/0"),
            vpnTunnelSpec().routes.map { it.cidr }
        )
    }
}
