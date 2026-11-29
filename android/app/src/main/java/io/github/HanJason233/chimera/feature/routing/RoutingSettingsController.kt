package io.github.HanJason233.chimera.feature.routing

import io.github.HanJason233.chimera.feature.settings.data.RoutingPreferences
import io.github.HanJason233.chimera.shared.model.DnsDomainStrategy
import io.github.HanJason233.chimera.shared.model.DnsSettings
import io.github.HanJason233.chimera.shared.model.ProxyMode
import io.github.HanJason233.chimera.shared.model.SmartRoutingDomainStrategy
import io.github.HanJason233.chimera.shared.model.SmartRoutingRule
import io.github.HanJason233.chimera.shared.model.SmartRoutingRuleAction
import io.github.HanJason233.chimera.shared.model.SmartRoutingRulesCodec
import io.github.HanJason233.chimera.shared.model.SmartRoutingSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RoutingSettingsController(
    private val scope: CoroutineScope,
    private val preferences: RoutingPreferences,
    private val restartVpnIfNeeded: (ProxyMode?) -> Unit
) {
    val dnsSettings = preferences.dnsSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        DnsSettings()
    )

    val smartRoutingSettings = preferences.smartRoutingSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        SmartRoutingSettings()
    )
    val globalRoutingSettings = preferences.globalRoutingSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        SmartRoutingSettings()
    )

    /** 路由规则页面按用户正在编辑的模式选择独立配置。 */
    fun routingSettings(mode: ProxyMode): StateFlow<SmartRoutingSettings> =
        if (mode == ProxyMode.GLOBAL) globalRoutingSettings else smartRoutingSettings

    // 自动化测试设置
    fun setRemoteDns(value: String) {
        scope.launch {
            preferences.setRemoteDns(value)
            restartVpnIfNeeded(null)
        }
    }

    fun setRemoteDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setRemoteDnsStrategy(strategy)
            restartVpnIfNeeded(null)
        }
    }

    fun setDirectDns(value: String) {
        scope.launch {
            preferences.setDirectDns(value)
            restartVpnIfNeeded(null)
        }
    }

    fun setDirectDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setDirectDnsStrategy(strategy)
            restartVpnIfNeeded(null)
        }
    }

    fun setServerDnsStrategy(strategy: DnsDomainStrategy) {
        scope.launch {
            preferences.setServerDnsStrategy(strategy)
            restartVpnIfNeeded(null)
        }
    }

    fun setDnsRoutingEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setDnsRoutingEnabled(enabled)
            restartVpnIfNeeded(null)
        }
    }

    fun setFakeDnsEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setFakeDnsEnabled(enabled)
            restartVpnIfNeeded(null)
        }
    }

    fun setSmartRoutingDomains(
        action: SmartRoutingRuleAction,
        domains: List<String>,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        scope.launch {
            preferences.setSmartRoutingDomains(action, domains, mode)
            restartVpnIfNeeded(mode)
        }
    }

    fun saveSmartRoutingRule(rule: SmartRoutingRule, mode: ProxyMode = ProxyMode.SMART) {
        scope.launch {
            preferences.saveSmartRoutingRule(rule, mode)
            restartVpnIfNeeded(mode)
        }
    }

    fun setSmartRoutingDomainStrategy(
        strategy: SmartRoutingDomainStrategy,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        scope.launch {
            preferences.setSmartRoutingDomainStrategy(strategy, mode)
            restartVpnIfNeeded(mode)
        }
    }

    fun importSmartRoutingRules(
        json: String,
        mode: ProxyMode = ProxyMode.SMART,
        onResult: (Boolean) -> Unit
    ) {
        scope.launch {
            val decoded = runCatching {
                withContext(Dispatchers.Default) { SmartRoutingRulesCodec.decode(json) }
            }.getOrNull()
            if (decoded == null) {
                onResult(false)
                return@launch
            }
            preferences.replaceSmartRoutingRules(decoded, mode)
            restartVpnIfNeeded(mode)
            onResult(true)
        }
    }

    fun deleteSmartRoutingRule(ruleId: String, mode: ProxyMode = ProxyMode.SMART) {
        scope.launch {
            preferences.deleteSmartRoutingRule(ruleId, mode)
            restartVpnIfNeeded(mode)
        }
    }

    fun setSmartRoutingRuleEnabled(
        ruleId: String,
        enabled: Boolean,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        scope.launch {
            preferences.setSmartRoutingRuleEnabled(ruleId, enabled, mode)
            restartVpnIfNeeded(mode)
        }
    }

    fun moveSmartRoutingRule(
        fromRuleId: String,
        toRuleId: String,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        scope.launch {
            preferences.moveSmartRoutingRule(fromRuleId, toRuleId, mode)
            restartVpnIfNeeded(mode)
        }
    }

    // 拖动结束时保存规则顺序，并按当前模式更新 VPN 配置。
    fun reorderSmartRoutingRules(orderedRuleIds: List<String>, mode: ProxyMode = ProxyMode.SMART) {
        scope.launch {
            preferences.reorderSmartRoutingRules(orderedRuleIds, mode)
            restartVpnIfNeeded(mode)
        }
    }
}
