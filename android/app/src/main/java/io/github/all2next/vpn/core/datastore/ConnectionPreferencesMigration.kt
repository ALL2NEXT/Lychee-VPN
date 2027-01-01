package io.github.all2next.vpn.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import org.json.JSONArray

/**
 * Converts the old nested GLOBAL/region selector path into one independent
 * manual/URLTest preference per group, then removes the retired policy fields.
 */
internal object ConnectionPreferencesMigration : DataMigration<Preferences> {
    private const val LEGACY_COUNTRY_PREFIX = "country:"
    private const val LEGACY_POLICY_MANUAL = "policy-manual"
    private const val LEGACY_POLICY_AUTO = "policy-auto"
    private const val LEGACY_COUNTRY_POLICY_PREFIX = "policy-country-"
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
        val manualNodes = parseAssignments(currentData[GROUP_MANUAL_NODES]).toMutableMap()
        val automaticGroups = currentData[GROUP_AUTOMATIC_MODES].orEmpty().toMutableSet()
        val legacySelectors = parseAssignments(currentData[POLICY_SELECTORS])
        var migratedSelectedGroup = parseMigratedGroup(currentData[SELECTED_NODE_GROUP_ID])

        if (legacySelectors.isNotEmpty()) {
            val root = legacySelectors[PROXY_KEY]
            val rootGroup = when {
                root == LEGACY_POLICY_MANUAL || root == LEGACY_POLICY_AUTO ->
                    NodeGroupKey.Region(GLOBAL_REGION_CODE)
                root?.startsWith(LEGACY_COUNTRY_POLICY_PREFIX) == true -> root
                    .removePrefix(LEGACY_COUNTRY_POLICY_PREFIX)
                    .takeIf(String::isNotBlank)
                    ?.let(NodeGroupKey::Region)
                root?.startsWith(RETIRED_CONTINENT_PREFIX) == true -> {
                    val child = legacySelectors[root]
                    child?.takeIf { it.startsWith(LEGACY_COUNTRY_POLICY_PREFIX) }
                        ?.removePrefix(LEGACY_COUNTRY_POLICY_PREFIX)
                        ?.takeIf(String::isNotBlank)
                        ?.let(NodeGroupKey::Region)
                        ?: NodeGroupKey.Region(GLOBAL_REGION_CODE)
                }
                else -> null
            }
            if (migratedSelectedGroup == null) migratedSelectedGroup = rootGroup
            if (root == LEGACY_POLICY_AUTO || rootGroup != null &&
                legacySelectors[groupPolicyTag(rootGroup)] == "$LEGACY_POLICY_AUTO" ||
                rootGroup != null && legacySelectors[groupPolicyTag(rootGroup)] ==
                "${groupPolicyTag(rootGroup)}-auto"
            ) {
                rootGroup?.let { automaticGroups += it.value }
            }
            legacySelectors.forEach { (tag, target) ->
                val group = when {
                    tag == LEGACY_POLICY_MANUAL -> NodeGroupKey.Region(GLOBAL_REGION_CODE)
                    tag.startsWith(LEGACY_COUNTRY_POLICY_PREFIX) -> tag
                        .removePrefix(LEGACY_COUNTRY_POLICY_PREFIX)
                        .takeIf(String::isNotBlank)
                        ?.let(NodeGroupKey::Region)
                    else -> null
                } ?: return@forEach
                if (target == LEGACY_POLICY_AUTO || target == "${groupPolicyTag(group)}-auto") {
                    automaticGroups += group.value
                } else {
                    parseNodeId(target)?.let { manualNodes[group.value] = it }
                }
            }
        }

        val legacyDirectNode = parseNodeId(currentData[SELECTED_NODE_ID])
        if (legacyDirectNode != null) {
            val fallbackGroup = migratedSelectedGroup ?: currentData[SELECTED_SUBSCRIPTION_SOURCE_ID]
                ?.takeIf(String::isNotBlank)
                ?.let(NodeGroupKey::Subscription)
            if (fallbackGroup != null) {
                migratedSelectedGroup = migratedSelectedGroup ?: fallbackGroup
                manualNodes.putIfAbsent(fallbackGroup.value, legacyDirectNode)
            }
        }

        val sources = currentData[REGION_GROUPING_SOURCE_IDS]
            ?: currentData[COUNTRY_GROUPING_SOURCE_IDS]

        return currentData.toMutablePreferences().apply {
            this[GROUP_MANUAL_NODES] = manualNodes.mapTo(mutableSetOf()) { (group, node) -> "$group=$node" }
            this[GROUP_AUTOMATIC_MODES] = automaticGroups
            migratedSelectedGroup?.let { this[SELECTED_NODE_GROUP_ID] = it.value }
            if (sources != null) this[REGION_GROUPING_SOURCE_IDS] = sources
            else remove(REGION_GROUPING_SOURCE_IDS)
            remove(POLICY_SELECTORS)
            remove(POLICY_UNFOLDED)
            remove(COUNTRY_GROUPING_SOURCE_IDS)
            remove(SELECTED_NODE_ID)
            remove(SELECTED_COUNTRY_CODE)
            for (key in routingKeys) {
                val raw = this[key] ?: continue
                val rules = runCatching<JSONArray> { JSONArray(raw as String) }.getOrNull() ?: continue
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

    private fun parseAssignments(entries: Set<String>?): Map<String, String> =
        entries.orEmpty().mapNotNull { entry ->
            val separator = entry.indexOf('=')
            if (separator <= 0) null else entry.substring(0, separator) to entry.substring(separator + 1)
        }.toMap()

    private fun parseMigratedGroup(raw: String?): NodeGroupKey? {
        val value = raw?.trim().orEmpty()
        return when {
            value.startsWith(LEGACY_COUNTRY_PREFIX) -> value.removePrefix(LEGACY_COUNTRY_PREFIX)
                .takeIf(String::isNotBlank)
                ?.let(NodeGroupKey::Region)
            else -> NodeGroupKey.parse(value)
        }
    }

    private fun parseNodeId(tag: String?): String? {
        val value = tag?.trim().orEmpty()
        return when {
            value.startsWith("official-") -> value.removePrefix("official-").takeIf(String::isNotBlank)
            value.startsWith("node-") -> value.removePrefix("node-").takeIf(String::isNotBlank)
            value.isNotBlank() && value != LEGACY_POLICY_AUTO && value != LEGACY_POLICY_MANUAL &&
                !value.startsWith("policy-") -> value
            else -> null
        }
    }

    private fun groupPolicyTag(group: NodeGroupKey?): String = when (group) {
        null -> ""
        is NodeGroupKey.Region -> if (group.regionCode == GLOBAL_REGION_CODE) {
            LEGACY_POLICY_MANUAL
        } else {
            "$LEGACY_COUNTRY_POLICY_PREFIX${group.regionCode}"
        }
        else -> ""
    }

    private const val PROXY_KEY = "proxy"
}
