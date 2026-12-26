package io.github.all2next.vpn.modules.routing.application

import android.content.Context
import io.github.all2next.vpn.modules.routing.data.RoutingProfilePreferences
import io.github.all2next.vpn.shared.model.IpAddressFamily
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.modules.routing.data.RoutingPreferences
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SmartRoutingDomainStrategy
import io.github.all2next.vpn.shared.model.SmartRoutingRule
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.modules.routing.data.SmartRoutingRulesCodec
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RoutingSettingsController(
    private val scope: CoroutineScope,
    private val context: Context,
    private val restartVpnIfNeeded: (ProxyMode?) -> Unit
) {
    private val preferences = RoutingPreferences(context)
    private val profiles = RoutingProfilePreferences(context)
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
    fun exportRoutingRules(rules: List<SmartRoutingRule>): String = SmartRoutingRulesCodec.encode(rules)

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

    fun applyPreset(
        preset: io.github.all2next.vpn.modules.routing.data.SmartRoutingPreset,
        mode: ProxyMode = ProxyMode.SMART,
        onResult: (Boolean) -> Unit
    ) {
        scope.launch {
            val decoded = runCatching {
                withContext(Dispatchers.IO) {
                    context.assets.open("routing-presets/${preset.assetName}").bufferedReader().use {
                        SmartRoutingRulesCodec.decode(it.readText())
                    }
                }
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

    val ipFamilySettings = profiles.ipFamilySettings.stateIn(
        scope,
        SharingStarted.Lazily,
        IpFamilyRoutingSettings.DEFAULT
    )

    fun setIpFamilyEnabled(family: IpAddressFamily, enabled: Boolean) {
        scope.launch {
            profiles.setIpFamilyEnabled(family, enabled)
            restartVpnIfNeeded(null)
        }
    }

    fun setPreferredIpFamily(family: IpAddressFamily) {
        scope.launch {
            profiles.setPreferredIpFamily(family)
            restartVpnIfNeeded(null)
        }
    }
}
