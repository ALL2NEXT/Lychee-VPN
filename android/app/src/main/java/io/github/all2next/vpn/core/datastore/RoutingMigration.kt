package io.github.all2next.vpn.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.ProxyMode

internal val ROUTING_RULES_JSON = stringPreferencesKey("routing_rules_json")
internal val ROUTING_BACKUP = stringPreferencesKey("archived_global_rules_json")
internal val PER_APP_INBOUND_ENABLED = booleanPreferencesKey("per_app_proxy_enabled")
internal val PER_APP_INBOUND_BYPASS_MODE = booleanPreferencesKey("per_app_proxy_bypass_mode")
internal val PER_APP_INBOUND_PACKAGES = stringSetPreferencesKey("per_app_proxy_packages")
internal val PROXY_MODE = stringPreferencesKey("proxy_mode")
internal val LAN_INBOUND_PROXY_MODE = stringPreferencesKey("lan_inbound_proxy_mode")

internal object RoutingMigration : DataMigration<Preferences> {
    private val enabled = booleanPreferencesKey("global_per_app_proxy_enabled")
    private val bypass = booleanPreferencesKey("global_per_app_proxy_bypass_mode")
    private val packages = stringSetPreferencesKey("global_per_app_proxy_packages")
    private val strategies = listOf("smart", "global").map { stringPreferencesKey(it + "_routing_domain_strategy") }
    private val modes = listOf(PROXY_MODE, LAN_INBOUND_PROXY_MODE)

    override suspend fun shouldMigrate(currentData: Preferences) =
        modes.any { currentData[it] == "SMART" } || strategies.any { it in currentData } ||
            SMART_ROUTING_RULES_JSON in currentData || GLOBAL_ROUTING_RULES_JSON in currentData ||
            enabled in currentData || bypass in currentData || packages in currentData

    override suspend fun migrate(currentData: Preferences) = currentData.toMutablePreferences().apply {
        modes.filter { this[it] == "SMART" }.forEach { this[it] = ProxyMode.RULE.name }
        strategies.forEach { remove(it) }
        this[SMART_ROUTING_RULES_JSON]?.let { this[ROUTING_RULES_JSON] = it }
        remove(SMART_ROUTING_RULES_JSON)
        this[GLOBAL_ROUTING_RULES_JSON]?.let { this[ROUTING_BACKUP] = it }
        remove(GLOBAL_ROUTING_RULES_JSON)
        if (enabled in this || bypass in this || packages in this) {
            val other = this[packages].orEmpty()
            val otherEnabled = this[enabled] == true
            val otherBypass = this[bypass] == true
            remove(packages)
            remove(enabled)
            remove(bypass)
            val local = this[PER_APP_INBOUND_PACKAGES].orEmpty()
            // Disabled or empty profiles previously captured all applications.
            if (otherEnabled && other.isNotEmpty()) {
                val unbounded = this[PER_APP_INBOUND_ENABLED] != true || local.isEmpty()
                val localBypass = this[PER_APP_INBOUND_BYPASS_MODE] == true
                this[PER_APP_INBOUND_ENABLED] = true
                this[PER_APP_INBOUND_BYPASS_MODE] = (unbounded || localBypass) && otherBypass
                this[PER_APP_INBOUND_PACKAGES] = when {
                    unbounded -> other
                    localBypass && otherBypass -> local + other
                    localBypass -> other - local
                    otherBypass -> local - other
                    else -> local intersect other
                }
            }
        }
    }.toPreferences()

    override suspend fun cleanUp() = Unit
}
