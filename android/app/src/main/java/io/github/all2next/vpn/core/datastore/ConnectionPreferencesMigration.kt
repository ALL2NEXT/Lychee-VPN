package io.github.all2next.vpn.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import org.json.JSONArray

internal object ConnectionPreferencesMigration : DataMigration<Preferences> {
    private const val LEGACY_COUNTRY_PREFIX = "country:"
    private const val RETIRED_CONTINENT_PREFIX = "policy-continent-"
    private val routingKeys = listOf(SMART_ROUTING_RULES_JSON, GLOBAL_ROUTING_RULES_JSON)

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        POLICY_SELECTORS in currentData ||
            POLICY_UNFOLDED in currentData ||
            COUNTRY_GROUPING_SOURCE_IDS in currentData ||
            SELECTED_COUNTRY_CODE in currentData ||
            currentData[SELECTED_NODE_GROUP_ID]?.startsWith(LEGACY_COUNTRY_PREFIX) == true ||
            routingKeys.any { currentData[it]?.contains("policy-") == true }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val sources = currentData[REGION_GROUPING_SOURCE_IDS]
            ?: currentData[COUNTRY_GROUPING_SOURCE_IDS]

        return currentData.toMutablePreferences().apply {
            parseMigratedGroup(currentData[SELECTED_NODE_GROUP_ID])?.let {
                this[SELECTED_NODE_GROUP_ID] = it.value
            }
            if (sources != null) this[REGION_GROUPING_SOURCE_IDS] = sources
            else remove(REGION_GROUPING_SOURCE_IDS)
            remove(POLICY_SELECTORS)
            remove(POLICY_UNFOLDED)
            remove(COUNTRY_GROUPING_SOURCE_IDS)
            remove(SELECTED_COUNTRY_CODE)
            for (key in routingKeys) {
                val raw = this[key] ?: continue
                val rules = runCatching<JSONArray> { JSONArray(raw) }.getOrNull() ?: continue
                var changed = false
                for (index in 0 until rules.length()) {
                    val rule = rules.optJSONObject(index) ?: continue
                    val outbound = rule.optString("outboundTag")
                    if (!outbound.startsWith("policy-")) continue
                    if (outbound.startsWith(RETIRED_CONTINENT_PREFIX)) {
                        rule.put("outboundTag", RoutingRuleAction.BLOCK.configTag)
                        rule.put("action", RoutingRuleAction.BLOCK.name)
                    } else {
                        rule.put("outboundTag", RoutingRuleAction.PROXY.configTag)
                        rule.put("action", RoutingRuleAction.PROXY.name)
                    }
                    changed = true
                }
                if (changed) this[key] = rules.toString()
            }
        }
    }

    override suspend fun cleanUp() = Unit

    private fun parseMigratedGroup(raw: String?): NodeGroupKey? {
        val value = raw?.trim().orEmpty()
        return when {
            value.startsWith(LEGACY_COUNTRY_PREFIX) -> value.removePrefix(LEGACY_COUNTRY_PREFIX)
                .takeIf(String::isNotBlank)
                ?.let(NodeGroupKey::Region)
            else -> NodeGroupKey.parse(value)
        }
    }
}
