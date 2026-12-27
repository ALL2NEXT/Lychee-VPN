package io.github.all2next.vpn.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.COUNTRY_PREFIX
import io.github.all2next.vpn.shared.model.GLOBAL_AUTO
import io.github.all2next.vpn.shared.model.GLOBAL_MANUAL
import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import org.json.JSONArray

internal val POLICY_SELECTORS = stringSetPreferencesKey("policy_selectors")
internal val POLICY_UNFOLDED = stringSetPreferencesKey("policy_unfolded")
internal val SMART_ROUTING_RULES_JSON = stringPreferencesKey("smart_routing_rules_json")
internal val GLOBAL_ROUTING_RULES_JSON = stringPreferencesKey("global_routing_rules_json")

/** Update both routing modes and the selected path before the first settings snapshot is read. */
internal object PolicyPreferencesMigration : DataMigration<Preferences> {
    private const val REMOVED_PREFIX = "policy-continent-"
    private val routingKeys = listOf(SMART_ROUTING_RULES_JSON, GLOBAL_ROUTING_RULES_JSON)

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[POLICY_SELECTORS].orEmpty().any {
            REMOVED_PREFIX in it || isLegacyGlobalAuto(it)
        } ||
            currentData[POLICY_UNFOLDED].orEmpty().any {
                it.startsWith(REMOVED_PREFIX) || isCountryAuto(it) || it == GLOBAL_AUTO
            } ||
            routingKeys.any { currentData[it]?.contains(REMOVED_PREFIX) == true }

    private fun isCountryAuto(tag: String) = tag.startsWith(COUNTRY_PREFIX) && tag.endsWith("-auto")
    private fun isLegacyGlobalAuto(entry: String): Boolean {
        val key = entry.substringBefore('=')
        val value = entry.substringAfter('=', "")
        return key == GLOBAL_AUTO || (key == GLOBAL_SELECTOR && value == GLOBAL_AUTO)
    }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        this[POLICY_SELECTORS]?.let { entries ->
            val saved = entries.associate { it.substringBefore('=') to it.substringAfter('=') }
            val root = saved[GLOBAL_SELECTOR]
            val selected = saved[root]
            val migrated = linkedMapOf<String, String>()
            saved.forEach { (key, value) ->
                if (key == GLOBAL_AUTO || key.startsWith(REMOVED_PREFIX) || value.startsWith(REMOVED_PREFIX)) {
                    return@forEach
                }
                migrated[key] = value
            }
            if (root != null && root.startsWith(REMOVED_PREFIX)) {
                val country = selected?.takeIf { it.startsWith(COUNTRY_PREFIX) && !isCountryAuto(it) }
                if (country != null) {
                    migrated[GLOBAL_SELECTOR] = country
                } else {
                    migrated[GLOBAL_SELECTOR] = GLOBAL_MANUAL
                    migrated[GLOBAL_MANUAL] = GLOBAL_AUTO
                }
            } else if (root == GLOBAL_AUTO) {
                migrated[GLOBAL_SELECTOR] = GLOBAL_MANUAL
                migrated[GLOBAL_MANUAL] = GLOBAL_AUTO
            }
            this[POLICY_SELECTORS] = buildSet {
                migrated.forEach { (key, value) -> add("$key=$value") }
            }
        }
        this[POLICY_UNFOLDED]?.let { tags ->
            this[POLICY_UNFOLDED] = tags.filterNot { it.startsWith(REMOVED_PREFIX) }
                .mapTo(mutableSetOf()) {
                    when {
                        isCountryAuto(it) -> it.removeSuffix("-auto")
                        it == GLOBAL_AUTO -> GLOBAL_MANUAL
                        else -> it
                    }
                }
        }
        for (key in routingKeys) {
            val raw = this[key]?.takeIf { REMOVED_PREFIX in it } ?: continue
            val rules = runCatching { JSONArray(raw) }.getOrNull() ?: continue
            var changed = false
            for (index in 0 until rules.length()) {
                val rule = rules.optJSONObject(index) ?: continue
                if (!rule.optString("outboundTag").startsWith(REMOVED_PREFIX)) continue
                // Missing policy targets already reject traffic. Preserve that behavior explicitly.
                rule.put("outboundTag", SmartRoutingRuleAction.BLOCK.configTag)
                rule.put("action", SmartRoutingRuleAction.BLOCK.name)
                changed = true
            }
            if (changed) this[key] = rules.toString()
        }
    }

    override suspend fun cleanUp() = Unit
}
