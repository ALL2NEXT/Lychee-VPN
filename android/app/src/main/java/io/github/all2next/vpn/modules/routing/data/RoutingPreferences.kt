package io.github.all2next.vpn.modules.routing.data

import android.content.Context
import io.github.all2next.vpn.core.datastore.settingsDataStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SmartRoutingDomainStrategy
import io.github.all2next.vpn.shared.model.SmartRoutingRule
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.modules.routing.data.SmartRoutingRulesCodec
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import io.github.all2next.vpn.shared.model.decodeRoutingRuleValues
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val DNS_REMOTE = stringPreferencesKey("dns_remote")
private val DNS_REMOTE_STRATEGY = stringPreferencesKey("dns_remote_strategy")
private val DNS_DIRECT = stringPreferencesKey("dns_direct")
private val DNS_DIRECT_STRATEGY = stringPreferencesKey("dns_direct_strategy")
private val DNS_SERVER_STRATEGY = stringPreferencesKey("dns_server_strategy")
private val DNS_ROUTING_ENABLED = booleanPreferencesKey("dns_routing_enabled")
private val DNS_FAKE_ENABLED = booleanPreferencesKey("dns_fake_enabled")
private val SMART_ROUTING_RULES_JSON = stringPreferencesKey("smart_routing_rules_json")
private val SMART_ROUTING_DOMAIN_STRATEGY =
    stringPreferencesKey("smart_routing_domain_strategy")
private val GLOBAL_ROUTING_RULES_JSON = stringPreferencesKey("global_routing_rules_json")
private val GLOBAL_ROUTING_DOMAIN_STRATEGY =
    stringPreferencesKey("global_routing_domain_strategy")

internal class RoutingPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    private val appContext = context.applicationContext

    private val initialRoutingRules: List<SmartRoutingRule> by lazy {
        runCatching {
            appContext.assets.open("routing-presets/china-whitelist.json")
                .bufferedReader(Charsets.UTF_8).use { SmartRoutingRulesCodec.decode(it.readText()) }
        }.getOrDefault(emptyList())
    }

    private val initialGlobalRoutingRules: List<SmartRoutingRule> by lazy {
        runCatching {
            appContext.assets.open("routing-presets/global.json")
                .bufferedReader(Charsets.UTF_8).use { SmartRoutingRulesCodec.decode(it.readText()) }
        }.getOrDefault(emptyList())
    }

    fun decodeDnsSettings(preferences: Preferences): DnsSettings = DnsSettings(
        remoteDns = DnsSettings.normalizeServerList(preferences[DNS_REMOTE])
            ?: DnsSettings.DEFAULT_REMOTE_DNS,
        remoteDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_REMOTE_STRATEGY]),
        directDns = DnsSettings.normalizeServerList(preferences[DNS_DIRECT])
            ?: DnsSettings.DEFAULT_DIRECT_DNS,
        directDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_DIRECT_STRATEGY]),
        serverDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_SERVER_STRATEGY]),
        dnsRoutingEnabled = preferences[DNS_ROUTING_ENABLED] ?: true,
        fakeDnsEnabled = preferences[DNS_FAKE_ENABLED] ?: true
    )

    fun decodeSmartRoutingSettings(
        preferences: Preferences,
        mode: ProxyMode = ProxyMode.SMART
    ): SmartRoutingSettings {
        val rulesKey = routingRulesKey(mode)
        val strategyKey = routingStrategyKey(mode)
        val rawRules = preferences[rulesKey]
        val stored = rawRules?.takeIf(String::isNotBlank)?.let(::decodeSmartRoutingRules)
        val defaultRules = if (mode == ProxyMode.GLOBAL) {
            initialGlobalRoutingRules
        } else {
            initialRoutingRules
        }
        // Remove domestic rules injected by older app versions. When they were the
        // entire stored list, migrate to v2rayNG's default white-list preset.
        val migratedRules = stored?.filterNot {
            it.type == SmartRoutingRuleType.DOMESTIC_DOMAIN ||
                it.type == SmartRoutingRuleType.DOMESTIC_IP ||
                it.id == "builtin_smart_domestic_domain" ||
                it.id == "builtin_smart_domestic_ip"
        }
        // 未保存规则时按模式加载默认预设；用户保存的空列表仍表示主动清空。
        val rules = when {
            rawRules.isNullOrBlank() -> defaultRules
            stored == null -> defaultRules
            stored.isEmpty() -> emptyList()
            migratedRules.isNullOrEmpty() -> defaultRules
            else -> migratedRules
        }
        val rawStrategy = preferences[strategyKey]
        return SmartRoutingSettings(
            rules = rules,
            domainStrategy = SmartRoutingDomainStrategy.entries.firstOrNull {
                it.name == rawStrategy || it.configValue == rawStrategy
            } ?: SmartRoutingDomainStrategy.AS_IS
        )
    }

    private fun routingRulesKey(mode: ProxyMode) =
        if (mode == ProxyMode.GLOBAL) GLOBAL_ROUTING_RULES_JSON else SMART_ROUTING_RULES_JSON

    private fun routingStrategyKey(mode: ProxyMode) =
        if (mode == ProxyMode.GLOBAL) GLOBAL_ROUTING_DOMAIN_STRATEGY else SMART_ROUTING_DOMAIN_STRATEGY

    private fun decodeSmartRoutingRules(json: String): List<SmartRoutingRule>? = runCatching {
        val array = JSONArray(json)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim().ifBlank { UUID.randomUUID().toString() }
                val name = item.optString("name").trim()
                    .ifBlank { item.optString("remarks").trim().ifBlank { "导入规则" } }
                val type = runCatching { SmartRoutingRuleType.valueOf(item.optString("type")) }
                    .getOrDefault(SmartRoutingRuleType.CUSTOM_RULE)
                val outboundTag = item.optString("outboundTag")
                    .takeUnless { it.isBlank() || it == "null" }
                    ?: runCatching { SmartRoutingRuleAction.valueOf(item.optString("action")).configTag }
                        .getOrDefault(SmartRoutingRuleAction.PROXY.configTag)
                val action = runCatching { SmartRoutingRuleAction.valueOf(item.optString("action")) }
                    .getOrElse { SmartRoutingRuleAction.fromOutboundTag(outboundTag) }
                fun readValues(vararg keys: String): List<String> {
                    for (key in keys) {
                        val array = item.optJSONArray(key)
                        if (array != null) return buildList {
                            for (valueIndex in 0 until array.length()) {
                                addAll(decodeRoutingRuleValues(array.optString(valueIndex)))
                            }
                        }.distinct()
                        val value = item.optString(key).takeUnless { it == "null" }.orEmpty()
                        if (value.isNotBlank()) return decodeRoutingRuleValues(value)
                    }
                    return emptyList()
                }
                val values = readValues("values")
                val domains = readValues("domains", "domain").ifEmpty {
                    if (type == SmartRoutingRuleType.CUSTOM_DOMAIN) values else emptyList()
                }
                val ips = readValues("ips", "ip").ifEmpty {
                    if (type == SmartRoutingRuleType.CUSTOM_IP) values else emptyList()
                }
                add(
                    SmartRoutingRule(
                        id = id,
                        name = name,
                        type = type,
                        action = action,
                        outboundTag = outboundTag,
                        values = values,
                        enabled = item.optBoolean("enabled", true),
                        locked = item.optBoolean("locked", false),
                        domains = domains,
                        ips = ips,
                        ports = item.optString("port").takeUnless { it == "null" || it.isBlank() }
                            ?: item.optString("ports").takeUnless { it == "null" }.orEmpty(),
                        network = item.optString("network").takeUnless { it == "null" }.orEmpty(),
                        protocols = readValues("protocols", "protocol"),
                        processes = readValues("processes", "process")
                    )
                )
            }
        }
    }.getOrNull()

    private fun encodeSmartRoutingRules(rules: List<SmartRoutingRule>): String =
        JSONArray().apply {
            rules.forEach { rule ->
                put(JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("type", rule.type.name)
                    put("action", rule.action.name)
                    put("outboundTag", rule.outboundTag)
                    put("values", JSONArray().apply { rule.values.forEach(::put) })
                    put("domains", JSONArray().apply { rule.domains.forEach(::put) })
                    put("ips", JSONArray().apply { rule.ips.forEach(::put) })
                    put("ports", rule.ports)
                    put("network", rule.network)
                    put("protocols", JSONArray().apply { rule.protocols.forEach(::put) })
                    put("process", JSONArray().apply { rule.processes.forEach(::put) })
                    put("enabled", rule.enabled)
                    put("locked", rule.locked)
                })
            }
        }.toString()

    val dnsSettings: Flow<DnsSettings> = store.data.map { preferences ->
        decodeDnsSettings(preferences)
    }

    suspend fun setRemoteDns(value: String) {
        DnsSettings.normalizeServerList(value)?.let { normalized ->
            store.edit { preferences -> preferences[DNS_REMOTE] = normalized }
        }
    }

    suspend fun setRemoteDnsStrategy(strategy: DnsDomainStrategy) {
        store.edit { preferences -> preferences[DNS_REMOTE_STRATEGY] = strategy.name }
    }

    suspend fun setDirectDns(value: String) {
        DnsSettings.normalizeServerList(value)?.let { normalized ->
            store.edit { preferences -> preferences[DNS_DIRECT] = normalized }
        }
    }

    suspend fun setDirectDnsStrategy(strategy: DnsDomainStrategy) {
        store.edit { preferences -> preferences[DNS_DIRECT_STRATEGY] = strategy.name }
    }

    suspend fun setServerDnsStrategy(strategy: DnsDomainStrategy) {
        store.edit { preferences -> preferences[DNS_SERVER_STRATEGY] = strategy.name }
    }

    suspend fun setDnsRoutingEnabled(enabled: Boolean) {
        store.edit { preferences -> preferences[DNS_ROUTING_ENABLED] = enabled }
    }

    suspend fun setFakeDnsEnabled(enabled: Boolean) {
        store.edit { preferences -> preferences[DNS_FAKE_ENABLED] = enabled }
    }

    val smartRoutingSettings: Flow<SmartRoutingSettings> = store.data.map { preferences ->
        decodeSmartRoutingSettings(preferences, ProxyMode.SMART)
    }
    val globalRoutingSettings: Flow<SmartRoutingSettings> = store.data.map { preferences ->
        decodeSmartRoutingSettings(preferences, ProxyMode.GLOBAL)
    }

    suspend fun setSmartRoutingDomains(
        action: SmartRoutingRuleAction,
        values: List<String>,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        store.edit { preferences ->
            val current = decodeSmartRoutingSettings(preferences, mode).rules
            val normalizedValues = values
                .flatMap { it.split(',', '\n') }
                .map(String::trim)
                .filter(String::isNotBlank)
                .distinct()
            val remaining = current.filterNot {
                it.type == SmartRoutingRuleType.CUSTOM_DOMAIN && it.action == action
            }
            val updated = if (normalizedValues.isEmpty()) {
                remaining
            } else {
                listOf(
                    SmartRoutingRule(
                        id = "custom_smart_${action.name.lowercase()}",
                        name = action.name,
                        type = SmartRoutingRuleType.CUSTOM_DOMAIN,
                        action = action,
                        values = normalizedValues,
                        domains = normalizedValues
                    )
                ) + remaining
            }
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(updated)
        }
    }

    suspend fun setSmartRoutingDomainStrategy(
        strategy: SmartRoutingDomainStrategy,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        store.edit { preferences -> preferences[routingStrategyKey(mode)] = strategy.configValue }
    }

    suspend fun saveSmartRoutingRule(rule: SmartRoutingRule, mode: ProxyMode = ProxyMode.SMART) {
        if (rule.name.isBlank()) return
        val domains = normalizeRoutingValues(rule.domains)
        val ips = normalizeRoutingValues(rule.ips)
        val protocols = normalizeRoutingValues(rule.protocols)
        val processes = normalizeRoutingValues(rule.processes)
        val normalized = rule.copy(
            name = rule.name.trim(),
            outboundTag = rule.outboundTag.trim().ifBlank { SmartRoutingRuleAction.PROXY.configTag },
            values = if (domains.isNotEmpty()) domains else ips,
            domains = domains,
            ips = ips,
            ports = rule.ports.trim(),
            network = rule.network.trim(),
            protocols = protocols,
            processes = processes
        )
        store.edit { preferences ->
            val rules = decodeSmartRoutingSettings(preferences, mode).rules
            val currentIndex = rules.indexOfFirst { it.id == rule.id }
            val updated = if (currentIndex >= 0) {
                rules.toMutableList().apply { this[currentIndex] = normalized }
            } else {
                rules.toMutableList().apply { add(0, normalized) }
            }
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(updated)
        }
    }

    suspend fun deleteSmartRoutingRule(ruleId: String, mode: ProxyMode = ProxyMode.SMART) {
        store.edit { preferences ->
            val rules = decodeSmartRoutingSettings(preferences, mode).rules
            if (rules.none { it.id == ruleId }) return@edit
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(
                rules.filterNot { it.id == ruleId }
            )
        }
    }

    suspend fun setSmartRoutingRuleEnabled(
        ruleId: String,
        enabled: Boolean,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        store.edit { preferences ->
            val rules = decodeSmartRoutingSettings(preferences, mode).rules
            if (rules.none { it.id == ruleId }) return@edit
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(
                rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
            )
        }
    }

    /** 对齐 v2rayNG：重置时先保留旧列表的锁定项，再追加导入规则。 */
    suspend fun replaceSmartRoutingRules(
        importedRules: List<SmartRoutingRule>,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        if (importedRules.isEmpty()) return
        store.edit { preferences ->
            val current = decodeSmartRoutingSettings(preferences, mode).rules
            val imported = importedRules
                .map { rule ->
                    val domains = normalizeRoutingValues(rule.domains.ifEmpty {
                        if (rule.type == SmartRoutingRuleType.CUSTOM_DOMAIN) rule.values else emptyList()
                    })
                    val ips = normalizeRoutingValues(rule.ips.ifEmpty {
                        if (rule.type == SmartRoutingRuleType.CUSTOM_IP) rule.values else emptyList()
                    })
                    rule.copy(
                        id = rule.id.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString(),
                        name = rule.name.trim().ifBlank { "导入规则" },
                        outboundTag = rule.outboundTag.trim().ifBlank {
                            SmartRoutingRuleAction.PROXY.configTag
                        },
                        values = if (domains.isNotEmpty()) domains else ips,
                        domains = domains,
                        ips = ips,
                        ports = rule.ports.trim(),
                        network = rule.network.trim(),
                        protocols = normalizeRoutingValues(rule.protocols),
                        processes = normalizeRoutingValues(rule.processes)
                    )
                }
            val keptLocked = current.filter { it.locked }
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(
                keptLocked + imported
            )
        }
    }

    suspend fun moveSmartRoutingRule(
        fromRuleId: String,
        toRuleId: String,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        if (fromRuleId == toRuleId) return
        store.edit { preferences ->
            val rules = decodeSmartRoutingSettings(preferences, mode).rules.toMutableList()
            val fromIndex = rules.indexOfFirst { it.id == fromRuleId }
            val toIndex = rules.indexOfFirst { it.id == toRuleId }
            if (fromIndex < 0 || toIndex < 0) return@edit
            val moved = rules.removeAt(fromIndex)
            rules.add(toIndex, moved)
            preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(rules)
        }
    }

    // 按界面传入的规则 ID 顺序重排，确认规则集合一致后再保存。
    suspend fun reorderSmartRoutingRules(
        orderedRuleIds: List<String>,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        store.edit { preferences ->
            val rules = decodeSmartRoutingSettings(preferences, mode).rules
            val rulesById = rules.associateBy(SmartRoutingRule::id)
            if (orderedRuleIds.size != rules.size || orderedRuleIds.toSet() != rulesById.keys) {
                return@edit
            }
            val reorderedRules = orderedRuleIds.map(rulesById::getValue)
            if (reorderedRules != rules) {
                preferences[routingRulesKey(mode)] = encodeSmartRoutingRules(reorderedRules)
            }
        }
    }

    private fun normalizeRoutingValues(values: List<String>): List<String> = values
        .flatMap(::decodeRoutingRuleValues)
        .filter(String::isNotBlank)
        .distinct()
}
