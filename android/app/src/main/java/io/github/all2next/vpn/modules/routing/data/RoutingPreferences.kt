package io.github.all2next.vpn.modules.routing.data

import android.content.Context
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.core.datastore.ROUTING_RULES_JSON
import io.github.all2next.vpn.core.datastore.ROUTING_BACKUP
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.shared.model.RoutingRuleAction
import io.github.all2next.vpn.shared.model.RoutingSettings
import io.github.all2next.vpn.shared.model.decodeRoutingRuleValues
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val DNS_REMOTE = stringPreferencesKey("dns_remote")
private val DNS_REMOTE_STRATEGY = stringPreferencesKey("dns_remote_strategy")
private val DNS_DIRECT = stringPreferencesKey("dns_direct")
private val DNS_DIRECT_STRATEGY = stringPreferencesKey("dns_direct_strategy")
private val DNS_SERVER_STRATEGY = stringPreferencesKey("dns_server_strategy")
private val DNS_ROUTING_ENABLED = booleanPreferencesKey("dns_routing_enabled")
private val DNS_FAKE_ENABLED = booleanPreferencesKey("dns_fake_enabled")

internal class RoutingPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    private val appContext = context.applicationContext

    private val initialRoutingRules: List<RoutingRule> by lazy {
        runCatching {
            appContext.assets.open("routing-presets/china-whitelist.json")
                .bufferedReader(Charsets.UTF_8).use { RoutingRulesCodec.decode(it.readText()) }
        }.getOrDefault(emptyList())
    }

    fun decodeDnsSettings(preferences: Preferences): DnsSettings = DnsSettings(
        remoteDns = DnsSettings.normalizeServer(preferences[DNS_REMOTE]?.lineSequence()?.firstOrNull())
            ?: DnsSettings.DEFAULT_REMOTE_DNS,
        remoteDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_REMOTE_STRATEGY]),
        directDns = DnsSettings.normalizeServer(preferences[DNS_DIRECT]?.lineSequence()?.firstOrNull())
            ?: DnsSettings.DEFAULT_DIRECT_DNS,
        directDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_DIRECT_STRATEGY]),
        serverDomainStrategy = DnsDomainStrategy.fromStorage(preferences[DNS_SERVER_STRATEGY]),
        dnsRoutingEnabled = preferences[DNS_ROUTING_ENABLED] ?: true,
        fakeDnsEnabled = preferences[DNS_FAKE_ENABLED] ?: true
    )

    fun decodeRoutingSettings(preferences: Preferences): RoutingSettings {
        val rules = preferences[ROUTING_RULES_JSON]?.let {
            runCatching { RoutingRulesCodec.decode(it, allowEmpty = true) }.getOrNull()
        }
        return RoutingSettings(rules ?: initialRoutingRules)
    }

    val dnsSettings: Flow<DnsSettings> = store.data.map { preferences ->
        decodeDnsSettings(preferences)
    }

    suspend fun setRemoteDns(value: String) {
        DnsSettings.normalizeServer(value)?.let { normalized ->
            store.edit { preferences -> preferences[DNS_REMOTE] = normalized }
        }
    }

    suspend fun setRemoteDnsStrategy(strategy: DnsDomainStrategy) {
        store.edit { preferences -> preferences[DNS_REMOTE_STRATEGY] = strategy.name }
    }

    suspend fun setDirectDns(value: String) {
        DnsSettings.normalizeServer(value)?.let { normalized ->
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

    val archivedRules = store.data.map { it[ROUTING_BACKUP] }

    val routingSettings: Flow<RoutingSettings> = store.data.map { preferences ->
        decodeRoutingSettings(preferences)
    }

    suspend fun saveRoutingRule(rule: RoutingRule) {
        if (rule.name.isBlank()) return
        val domains = normalizeRoutingValues(rule.domains)
        val ips = normalizeRoutingValues(rule.ips)
        val protocols = normalizeRoutingValues(rule.protocols)
        val processes = normalizeRoutingValues(rule.processes)
        val normalized = rule.copy(
            name = rule.name.trim(),
            outboundTag = rule.outboundTag.trim().ifBlank { RoutingRuleAction.PROXY.configTag },
            domains = domains,
            ips = ips,
            ports = rule.ports.trim(),
            network = rule.network.trim(),
            protocols = protocols,
            processes = processes
        )
        store.edit { preferences ->
            val rules = decodeRoutingSettings(preferences).rules
            val currentIndex = rules.indexOfFirst { it.id == rule.id }
            val updated = if (currentIndex >= 0) {
                rules.toMutableList().apply { this[currentIndex] = normalized }
            } else {
                rules.toMutableList().apply { add(0, normalized) }
            }
            preferences[ROUTING_RULES_JSON] = RoutingRulesCodec.encode(updated)
        }
    }

    suspend fun deleteRoutingRule(ruleId: String) {
        store.edit { preferences ->
            val rules = decodeRoutingSettings(preferences).rules
            if (rules.none { it.id == ruleId }) return@edit
            preferences[ROUTING_RULES_JSON] = RoutingRulesCodec.encode(
                rules.filterNot { it.id == ruleId }
            )
        }
    }

    suspend fun setRoutingRuleEnabled(
        ruleId: String,
        enabled: Boolean,
    ) {
        store.edit { preferences ->
            val rules = decodeRoutingSettings(preferences).rules
            if (rules.none { it.id == ruleId }) return@edit
            preferences[ROUTING_RULES_JSON] = RoutingRulesCodec.encode(
                rules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
            )
        }
    }

    /** 对齐 v2rayNG：重置时先保留旧列表的锁定项，再追加导入规则。 */
    suspend fun replaceRoutingRules(importedRules: List<RoutingRule>) {
        if (importedRules.isEmpty()) return
        store.edit { preferences ->
            val current = decodeRoutingSettings(preferences).rules
            val keptLocked = current.filter { it.locked }
            preferences[ROUTING_RULES_JSON] = RoutingRulesCodec.encode(
                (keptLocked + importedRules).distinctBy(RoutingRule::id)
            )
        }
    }

    // 按界面传入的规则 ID 顺序重排，确认规则集合一致后再保存。
    suspend fun reorderRoutingRules(orderedRuleIds: List<String>) {
        store.edit { preferences ->
            val rules = decodeRoutingSettings(preferences).rules
            val rulesById = rules.associateBy(RoutingRule::id)
            if (orderedRuleIds.size != rules.size || orderedRuleIds.toSet() != rulesById.keys) {
                return@edit
            }
            val reorderedRules = orderedRuleIds.map(rulesById::getValue)
            if (reorderedRules != rules) {
                preferences[ROUTING_RULES_JSON] = RoutingRulesCodec.encode(reorderedRules)
            }
        }
    }

    private fun normalizeRoutingValues(values: List<String>): List<String> = values
        .flatMap(::decodeRoutingRuleValues)
        .filter(String::isNotBlank)
        .distinct()
}
