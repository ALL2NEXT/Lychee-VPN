package io.github.all2next.vpn.core.datastore

import android.app.Application
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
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
        for (mode in listOf(ProxyMode.SMART, ProxyMode.GLOBAL)) {
            val decoded = prefs.decodeSmartRoutingSettings(after, mode).rules
            assertEquals(listOf("block", "$country-auto"), decoded.map { it.outboundTag })
            assertEquals(SmartRoutingRuleAction.BLOCK, decoded.first().action)
            assertEquals(listOf("a.example"), decoded.first().domains)
            assertFalse(decoded.last().enabled)
        }
    }
}
