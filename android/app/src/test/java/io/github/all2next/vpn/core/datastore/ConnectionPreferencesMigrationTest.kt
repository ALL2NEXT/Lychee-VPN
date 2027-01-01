package io.github.all2next.vpn.core.datastore

import android.app.Application
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class ConnectionPreferencesMigrationTest {
    private val migration = ConnectionPreferencesMigration
    private val japan = NodeGroupKey.Region("JP")
    private val global = NodeGroupKey.Region(GLOBAL_REGION_CODE)

    @Test fun nestedSelectorPathsBecomeIndependentPerGroupPreferences() = runBlocking {
        val before = preferencesOf(
            POLICY_SELECTORS to setOf(
                "proxy=policy-country-JP",
                "policy-country-JP=official-a",
                "policy-manual=policy-auto",
                "policy-country-DE=policy-country-DE-auto"
            ),
            POLICY_UNFOLDED to setOf("proxy", "policy-country-DE"),
            COUNTRY_GROUPING_SOURCE_IDS to setOf("subscription:a")
        )
        assertTrue(migration.shouldMigrate(before))
        val after = migration.migrate(before)
        assertFalse(migration.shouldMigrate(after))
        val connection = NodeSelectionPreferences.decode(after)
        assertEquals(japan, connection.selectedGroup)
        assertEquals("a", connection.manualNodeId(japan))
        assertFalse(connection.isAutomatic(japan))
        assertTrue(connection.isAutomatic(NodeGroupKey.Region("DE")))
        assertTrue(connection.isAutomatic(global))
        assertEquals(setOf("subscription:a"), connection.sources)
        assertNull(after[POLICY_SELECTORS])
        assertNull(after[POLICY_UNFOLDED])
        assertNull(after[COUNTRY_GROUPING_SOURCE_IDS])
        assertNull(after[SELECTED_NODE_ID])
    }

    @Test fun retiredContinentRootFallsBackToSelectedRegionOrGlobal() = runBlocking {
        val continent = "policy-continent-ASIA"
        val selectedRegion = migration.migrate(
            preferencesOf(
                POLICY_SELECTORS to setOf(
                    "proxy=$continent",
                    "$continent=policy-country-JP",
                    "policy-country-JP=node-a"
                )
            )
        )
        val regionConnection = NodeSelectionPreferences.decode(selectedRegion)
        assertEquals(japan, regionConnection.selectedGroup)
        assertEquals("a", regionConnection.manualNodeId(japan))

        val fallbackGlobal = migration.migrate(
            preferencesOf(
                POLICY_SELECTORS to setOf(
                    "proxy=$continent",
                    "$continent=policy-auto",
                    "policy-country-DE=policy-country-DE-auto"
                )
            )
        )
        val globalConnection = NodeSelectionPreferences.decode(fallbackGlobal)
        assertEquals(global, globalConnection.selectedGroup)
        assertTrue(globalConnection.isAutomatic(NodeGroupKey.Region("DE")))
    }

    @Test fun legacyDirectNodeMovesIntoItsSelectedGroupWhenAvailable() = runBlocking {
        val after = migration.migrate(
            preferencesOf(
                SELECTED_NODE_GROUP_ID to "subscription:official-first",
                SELECTED_NODE_ID to "node-a"
            )
        )
        val connection = NodeSelectionPreferences.decode(after)
        assertEquals(NodeGroupKey.Subscription("official-first"), connection.selectedGroup)
        assertEquals(
            "a",
            connection.manualNodeId(NodeGroupKey.Subscription("official-first"))
        )
        assertNull(after[SELECTED_NODE_ID])
    }

    @Test
    fun legacyGroupRoutingTargetsMoveToCurrentProxyWhileRetiredContinentTargetsBlock() = runBlocking {
        val rules = """[
            {"id":"1","action":"GROUP","outboundTag":"policy-country-JP","domain":["jp.example"]},
            {"id":"2","action":"GROUP","outboundTag":"policy-continent-EUROPE","domain":["old.example"]},
            {"id":"3","action":"DIRECT","outboundTag":"direct","domain":["cn.example"]}
        ]"""
        val before = preferencesOf(
            SMART_ROUTING_RULES_JSON to rules,
            GLOBAL_ROUTING_RULES_JSON to rules
        )
        assertTrue(migration.shouldMigrate(before))
        val after = migration.migrate(before)
        assertFalse(migration.shouldMigrate(after))
        val prefs = RoutingPreferences(RuntimeEnvironment.getApplication(), MemoryPreferences())
        val unified = RoutingMigration.migrate(after)
        val decoded = prefs.decodeRoutingSettings(unified).rules
        assertEquals(listOf("proxy", "block", "direct"), decoded.map { it.outboundTag })
        assertEquals(RoutingRuleAction.PROXY, decoded[0].action)
        assertEquals(RoutingRuleAction.BLOCK, decoded[1].action)
        assertEquals(RoutingRuleAction.DIRECT, decoded[2].action)
    }

    private fun preferencesOf(vararg pairs: Preferences.Pair<*>): Preferences =
        mutablePreferencesOf(*pairs)
}
