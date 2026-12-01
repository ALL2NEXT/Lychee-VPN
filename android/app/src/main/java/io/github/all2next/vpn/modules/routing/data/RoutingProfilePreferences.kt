package io.github.all2next.vpn.modules.routing.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.IPv6RoutingMode
import io.github.all2next.vpn.shared.model.IpAddressFamily
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.toIpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.toLegacyIPv6RoutingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class RoutingProfilePreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        // Keep these persisted names so the terminology change preserves existing selections.
        private val PER_APP_INBOUND_ENABLED = booleanPreferencesKey("per_app_proxy_enabled")
        private val PER_APP_INBOUND_BYPASS_MODE = booleanPreferencesKey("per_app_proxy_bypass_mode")
        private val PER_APP_INBOUND_PACKAGES = stringSetPreferencesKey("per_app_proxy_packages")
        // 旧版分应用范围作为智能模式配置保留，全局模式另存一份。
        private val GLOBAL_PER_APP_INBOUND_ENABLED = booleanPreferencesKey("global_per_app_proxy_enabled")
        private val GLOBAL_PER_APP_INBOUND_BYPASS_MODE = booleanPreferencesKey("global_per_app_proxy_bypass_mode")
        private val GLOBAL_PER_APP_INBOUND_PACKAGES = stringSetPreferencesKey("global_per_app_proxy_packages")
        // 旧版模式仅用于兼容读取，并迁移到新的地址族设置。
        private val LEGACY_IPV6_ROUTING_MODE = stringPreferencesKey("ipv6_routing_mode")
        private val IPV4_ROUTING_ENABLED = booleanPreferencesKey("ipv4_routing_enabled")
        private val IPV6_ROUTING_ENABLED = booleanPreferencesKey("ipv6_routing_enabled")
        private val IP_ROUTING_PREFERRED_FAMILY = stringPreferencesKey("ip_routing_preferred_family")
    }

    val perAppInboundSettings: Flow<PerAppInboundSettings> = perAppInboundSettings(ProxyMode.SMART)
    val globalPerAppInboundSettings: Flow<PerAppInboundSettings> = perAppInboundSettings(ProxyMode.GLOBAL)

    /** 按全局/智能模式分别读取 VPN 作用范围。 */
    fun perAppInboundSettings(mode: ProxyMode): Flow<PerAppInboundSettings> = store.data.map { preferences ->
        decodePerAppInboundSettings(preferences, mode)
    }

    suspend fun setPerAppInboundSettings(
        settings: PerAppInboundSettings,
        mode: ProxyMode = ProxyMode.SMART
    ) {
        val enabledKey = perAppEnabledKey(mode)
        val bypassModeKey = perAppBypassModeKey(mode)
        val packagesKey = perAppPackagesKey(mode)
        store.edit { preferences ->
            preferences[enabledKey] = settings.enabled
            preferences[bypassModeKey] = settings.bypassMode
            val cleanPackages = settings.selectedPackages.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            if (cleanPackages.isEmpty()) {
                preferences.remove(packagesKey)
            } else {
                preferences[packagesKey] = cleanPackages
            }
        }
    }

    fun decodePerAppInboundSettings(
        preferences: Preferences,
        mode: ProxyMode
    ): PerAppInboundSettings {
        // 首次升级时旧版范围同时用于两种模式；全局配置首次保存后即与智能配置分离。
        val hasGlobalProfile = preferences[GLOBAL_PER_APP_INBOUND_ENABLED] != null ||
            preferences[GLOBAL_PER_APP_INBOUND_BYPASS_MODE] != null ||
            preferences[GLOBAL_PER_APP_INBOUND_PACKAGES] != null
        val storageMode = if (mode == ProxyMode.GLOBAL && !hasGlobalProfile) {
            ProxyMode.SMART
        } else {
            mode
        }
        return PerAppInboundSettings(
            enabled = preferences[perAppEnabledKey(storageMode)] ?: false,
            bypassMode = preferences[perAppBypassModeKey(storageMode)] ?: false,
            selectedPackages = preferences[perAppPackagesKey(storageMode)]?.toSet() ?: emptySet()
        )
    }

    private fun perAppEnabledKey(mode: ProxyMode) =
        if (mode == ProxyMode.GLOBAL) GLOBAL_PER_APP_INBOUND_ENABLED else PER_APP_INBOUND_ENABLED

    private fun perAppBypassModeKey(mode: ProxyMode) =
        if (mode == ProxyMode.GLOBAL) GLOBAL_PER_APP_INBOUND_BYPASS_MODE else PER_APP_INBOUND_BYPASS_MODE

    private fun perAppPackagesKey(mode: ProxyMode) =
        if (mode == ProxyMode.GLOBAL) GLOBAL_PER_APP_INBOUND_PACKAGES else PER_APP_INBOUND_PACKAGES

    val ipFamilySettings: Flow<IpFamilyRoutingSettings> = store.data.map(::decodeIpFamilySettings)

    suspend fun setIpFamilySettings(settings: IpFamilyRoutingSettings) {
        store.edit { preferences ->
            preferences.writeIpFamilySettings(settings)
        }
    }

    suspend fun setIpFamilyEnabled(family: IpAddressFamily, enabled: Boolean) {
        store.edit { preferences ->
            val current = decodeIpFamilySettings(preferences)
            val updated = when (family) {
                IpAddressFamily.IPV4 -> current.withIpv4Enabled(enabled)
                IpAddressFamily.IPV6 -> current.withIpv6Enabled(enabled)
            }
            preferences.writeIpFamilySettings(updated)
        }
    }

    suspend fun setPreferredIpFamily(family: IpAddressFamily) {
        store.edit { preferences ->
            val current = decodeIpFamilySettings(preferences)
            preferences.writeIpFamilySettings(current.withPreferredFamily(family))
        }
    }

    @Deprecated("Use ipFamilySettings")
    val ipv6RoutingMode: Flow<IPv6RoutingMode> = ipFamilySettings.map { it.toLegacyIPv6RoutingMode() }

    @Deprecated("Use setIpFamilySettings")
    suspend fun setIPv6RoutingMode(mode: IPv6RoutingMode) = setIpFamilySettings(mode.toIpFamilyRoutingSettings())

    fun decodeIpFamilySettings(preferences: Preferences): IpFamilyRoutingSettings {
        val hasNewSettings = IPV4_ROUTING_ENABLED in preferences ||
            IPV6_ROUTING_ENABLED in preferences || IP_ROUTING_PREFERRED_FAMILY in preferences
        if (!hasNewSettings) {
            val legacyMode = preferences[LEGACY_IPV6_ROUTING_MODE]
                ?.let { runCatching { IPv6RoutingMode.valueOf(it) }.getOrNull() }
            return (legacyMode?.toIpFamilyRoutingSettings() ?: IpFamilyRoutingSettings.DEFAULT).normalized()
        }

        val preferredFamily = preferences[IP_ROUTING_PREFERRED_FAMILY]
            ?.let { runCatching { IpAddressFamily.valueOf(it) }.getOrNull() }
            ?: IpAddressFamily.IPV4
        return IpFamilyRoutingSettings(
            ipv4Enabled = preferences[IPV4_ROUTING_ENABLED] ?: true,
            ipv6Enabled = preferences[IPV6_ROUTING_ENABLED] ?: false,
            preferredFamily = preferredFamily
        ).normalized()
    }

    private fun MutablePreferences.writeIpFamilySettings(settings: IpFamilyRoutingSettings) {
        val normalized = settings.normalized()
        this[IPV4_ROUTING_ENABLED] = normalized.ipv4Enabled
        this[IPV6_ROUTING_ENABLED] = normalized.ipv6Enabled
        this[IP_ROUTING_PREFERRED_FAMILY] = normalized.preferredFamily.name
        remove(LEGACY_IPV6_ROUTING_MODE)
    }
}
