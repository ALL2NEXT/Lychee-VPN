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

    @Test fun retiredSelectorsAreDiscarded() = runBlocking {
        val before = preferencesOf(POLICY_SELECTORS to setOf("proxy=node-a"))
        val after = migration.migrate(before)
        assertNull(after[POLICY_SELECTORS])
        assertNull(NodeSelectionPreferences.decode(after).selectedNodeId)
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
