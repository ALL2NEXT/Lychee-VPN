package io.github.all2next.vpn.core.datastore

import android.app.Application
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class PolicyPreferencesMigrationTest {
    private val migration = PolicyPreferencesMigration
    private val old = "policy-continent-ASIA"
    private val country = "policy-country-JP"

    @Test fun promotesSelectedCountryAndMergesExpansionWithoutLosingManualPicks() = runBlocking {
        val before = preferencesOf(
            POLICY_SELECTORS to setOf("proxy=$old", "$old=$country", "$country=official-a",
                "policy-manual=node-b", "policy-country-DE=node-c", "policy-continent-EUROPE=policy-country-DE"),
            POLICY_UNFOLDED to setOf("proxy", "policy-auto", old, "$old-auto", "$country-auto", "policy-country-DE"),
            stringSetPreferencesKey("country_grouping_source_ids") to setOf("subscription:a")
        )
        assertTrue(migration.shouldMigrate(before))
        val after = migration.migrate(before)
        assertFalse(migration.shouldMigrate(after))
        val policy = NodeSelectionPreferences.decodePolicy(after)
        assertEquals(mapOf("proxy" to country, country to "official-a", "policy-manual" to "node-b",
            "policy-country-DE" to "node-c"), policy.saved)
        assertEquals(setOf("proxy", "policy-manual", country, "policy-country-DE"), policy.unfolded)
        assertEquals(setOf("subscription:a"), policy.sources)
    }

    @Test fun missingOrAutomaticParentFallsBackToGlobalAutoAndKeepsCountryDefaults() = runBlocking {
        for (entries in listOf(setOf("proxy=$old"), setOf("proxy=$old", "$old=$old-auto"))) {
            val after = migration.migrate(preferencesOf(POLICY_SELECTORS to entries + "$country=$country-auto"))
            assertEquals(
                setOf("proxy=policy-manual", "policy-manual=policy-auto", "$country=$country-auto"),
                after[POLICY_SELECTORS]
            )
            assertFalse(migration.shouldMigrate(after))
        }
    }

    @Test fun directGlobalAutoPathAndExpansionMoveIntoMergedGlobalGroup() = runBlocking {
        val before = preferencesOf(
            POLICY_SELECTORS to setOf("proxy=policy-auto", "policy-auto=stale-node",
                "policy-country-DE=node-c"),
            POLICY_UNFOLDED to setOf("proxy", "policy-auto", "policy-country-JP")
        )
        assertTrue(migration.shouldMigrate(before))
        val after = migration.migrate(before)
        assertEquals(
            setOf("proxy=policy-manual", "policy-manual=policy-auto", "policy-country-DE=node-c"),
            after[POLICY_SELECTORS]
        )
        assertEquals(
            setOf("proxy", "policy-manual", "policy-country-JP"),
            after[POLICY_UNFOLDED]
        )
        assertFalse(migration.shouldMigrate(after))
    }

    @Test fun existingGlobalPolicyOutboundReferencesRemainUnchanged() = runBlocking {
        val rules = """[{"id":"1","action":"GROUP","outboundTag":"policy-auto"},
            {"id":"2","action":"GROUP","outboundTag":"policy-manual"}]"""
        val before = preferencesOf(SMART_ROUTING_RULES_JSON to rules, GLOBAL_ROUTING_RULES_JSON to rules)
        assertFalse(migration.shouldMigrate(before))
        assertEquals(rules, before[SMART_ROUTING_RULES_JSON])
        assertEquals(rules, before[GLOBAL_ROUTING_RULES_JSON])
    }

    @Test fun retiredRoutingTargetsStayBlockedInBothModesWithoutAlteringOtherRules() = runBlocking {
        val rules = """[{"id":"1","action":"GROUP","outboundTag":"$old-auto","domain":["a.example"]},
            {"id":"2","action":"GROUP","outboundTag":"$country-auto","enabled":false}]"""
        val before = preferencesOf(SMART_ROUTING_RULES_JSON to rules, GLOBAL_ROUTING_RULES_JSON to rules)
        assertTrue(migration.shouldMigrate(before))
        val after = migration.migrate(before)
        assertFalse(migration.shouldMigrate(after))
        val prefs = RoutingPreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        val unified = RoutingMigration.migrate(after)
        val decoded = prefs.decodeRoutingSettings(unified).rules
        assertEquals(listOf("block", "$country-auto"), decoded.map { it.outboundTag })
        assertEquals(RoutingRuleAction.BLOCK, decoded.first().action)
        assertEquals(listOf("a.example"), decoded.first().domains)
        assertFalse(decoded.last().enabled)
        assertEquals(after[GLOBAL_ROUTING_RULES_JSON], unified[ROUTING_BACKUP])
    }

    @Test fun legacyValuesAndExplicitEmptyListRoundTripWithoutBuiltins() = runBlocking {
        val prefs = RoutingPreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        val raw = """[{"type":"DOMESTIC_DOMAIN"},{"id":"x","type":"CUSTOM_DOMAIN",
            "name":"choice","values":["a.example"],"action":"DIRECT","locked":true}]"""
        val after = RoutingMigration.migrate(preferencesOf(SMART_ROUTING_RULES_JSON to raw))
        val rules = prefs.decodeRoutingSettings(after).rules
        assertEquals(listOf("a.example"), rules.single().domains)
        assertTrue(rules.single().locked)
        assertEquals("direct", rules.single().outboundTag)
        val codec = io.github.all2next.vpn.modules.routing.data.RoutingRulesCodec
        assertEquals(rules, codec.decode(codec.encode(rules)))
        assertTrue(prefs.decodeRoutingSettings(preferencesOf(ROUTING_RULES_JSON to "[]")).rules.isEmpty())
    }

    @Test fun disjointAllowlistsNeverBecomeAnUnrestrictedTunnel() = runBlocking {
        val before = preferencesOf(
            PER_APP_INBOUND_ENABLED to true, PER_APP_INBOUND_PACKAGES to setOf("old.local"),
            booleanPreferencesKey("global_per_app_proxy_enabled") to true,
            stringSetPreferencesKey("global_per_app_proxy_packages") to setOf("old.global")
        )
        val after = RoutingMigration.migrate(before)
        assertTrue(after[PER_APP_INBOUND_ENABLED] == true)
        assertFalse(after[PER_APP_INBOUND_BYPASS_MODE] == true)
        assertTrue(after[PER_APP_INBOUND_PACKAGES].orEmpty().isEmpty())
        assertFalse(RoutingMigration.shouldMigrate(after))
    }

    @Test fun migrateOnceAndIntersectCapturedApplications() = runBlocking {
        for (local in listOf(false, true)) for (other in listOf(false, true)) {
            val before = preferencesOf(
                PROXY_MODE to "SMART", LAN_INBOUND_PROXY_MODE to "SMART",
                SMART_ROUTING_RULES_JSON to "[]", GLOBAL_ROUTING_RULES_JSON to "raw backup",
                PER_APP_INBOUND_ENABLED to true, PER_APP_INBOUND_BYPASS_MODE to local,
                PER_APP_INBOUND_PACKAGES to setOf("a", "b"),
                booleanPreferencesKey("global_per_app_proxy_enabled") to true,
                booleanPreferencesKey("global_per_app_proxy_bypass_mode") to other,
                stringSetPreferencesKey("global_per_app_proxy_packages") to setOf("b", "c")
            )
            assertTrue(RoutingMigration.shouldMigrate(before))
            val after = RoutingMigration.migrate(before)
            assertFalse(RoutingMigration.shouldMigrate(after))
            assertEquals("RULE", after[PROXY_MODE])
            assertEquals("RULE", after[LAN_INBOUND_PROXY_MODE])
            assertEquals("[]", after[ROUTING_RULES_JSON])
            assertEquals("raw backup", after[ROUTING_BACKUP])
            assertNull(after[GLOBAL_ROUTING_RULES_JSON])
            assertEquals(local && other, after[PER_APP_INBOUND_BYPASS_MODE])
            for (app in listOf("a", "b", "c", "d")) {
                val expected = ((app in setOf("a", "b")) != local) && ((app in setOf("b", "c")) != other)
                assertEquals(expected, (app in after[PER_APP_INBOUND_PACKAGES].orEmpty()) != (local && other))
            }
        }
    }
}
