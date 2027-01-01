package io.github.all2next.vpn.modules.routing.application

import android.content.Context
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.modules.routing.data.RoutingRulesCodec
import io.github.all2next.vpn.shared.model.RoutingSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RoutingSettingsController(
    private val scope: CoroutineScope,
    private val context: Context,
    private val restartVpnIfNeeded: () -> Unit
) {
    private val preferences = RoutingPreferences(context)
    val dnsSettings = preferences.dnsSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        DnsSettings()
    )

    val routingSettings = preferences.routingSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        RoutingSettings()
    )

    val archivedRules = preferences.archivedRules

    fun importRules(json: String, onResult: (Boolean) -> Unit) {
        scope.launch {
            val rules = withContext(Dispatchers.Default) { runCatching { RoutingRulesCodec.decode(json) }.getOrNull() }
            if (rules != null) {
                preferences.replaceRoutingRules(rules)
                restartVpnIfNeeded()
            }
            onResult(rules != null)
        }
    }

    fun exportRoutingRules(rules: List<RoutingRule>): String = RoutingRulesCodec.encode(rules)

    fun setRemoteDns(value: String) {
        scope.launch {
            preferences.setRemoteDns(value)
            restartVpnIfNeeded()
        }
    }

    fun setRemoteDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setRemoteDnsStrategy(strategy)
            restartVpnIfNeeded()
        }
    }

    fun setDirectDns(value: String) {
        scope.launch {
            preferences.setDirectDns(value)
            restartVpnIfNeeded()
        }
    }

    fun setDirectDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setDirectDnsStrategy(strategy)
            restartVpnIfNeeded()
        }
    }

    fun setServerDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setServerDnsStrategy(strategy)
            restartVpnIfNeeded()
        }
    }

    fun setDnsRoutingEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setDnsRoutingEnabled(enabled)
            restartVpnIfNeeded()
        }
    }

    fun setFakeDnsEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setFakeDnsEnabled(enabled)
            restartVpnIfNeeded()
        }
    }

    fun saveRoutingRule(rule: RoutingRule) {
        scope.launch {
            preferences.saveRoutingRule(rule)
            restartVpnIfNeeded()
        }
    }

    fun applyPreset(
        preset: io.github.all2next.vpn.modules.routing.data.RoutingPreset,
        onResult: (Boolean) -> Unit
    ) {
        scope.launch {
            val decoded = runCatching {
                withContext(Dispatchers.IO) {
                    context.assets.open("routing-presets/${preset.assetName}").bufferedReader().use {
                        RoutingRulesCodec.decode(it.readText())
                    }
                }
            }.getOrNull()
            if (decoded == null) {
                onResult(false)
                return@launch
            }
            preferences.replaceRoutingRules(decoded)
            restartVpnIfNeeded()
            onResult(true)
        }
    }

    fun deleteRoutingRule(ruleId: String) {
        scope.launch {
            preferences.deleteRoutingRule(ruleId)
            restartVpnIfNeeded()
        }
    }

    fun setRoutingRuleEnabled(
        ruleId: String,
        enabled: Boolean,
    ) {
        scope.launch {
            preferences.setRoutingRuleEnabled(ruleId, enabled)
            restartVpnIfNeeded()
        }
    }

    fun reorderRoutingRules(orderedRuleIds: List<String>) {
        scope.launch {
            preferences.reorderRoutingRules(orderedRuleIds)
            restartVpnIfNeeded()
        }
    }

}
