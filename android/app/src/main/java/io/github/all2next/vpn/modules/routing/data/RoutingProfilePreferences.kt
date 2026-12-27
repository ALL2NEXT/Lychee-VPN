package io.github.all2next.vpn.modules.routing.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.shared.model.ProxyMode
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
}
