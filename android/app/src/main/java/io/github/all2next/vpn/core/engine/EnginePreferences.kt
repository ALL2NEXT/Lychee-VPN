package io.github.all2next.vpn.core.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class EnginePreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val LEGACY_VPN_INBOUND_MODE = stringPreferencesKey("vpn_inbound_mode")
        private val SING_BOX_VPN_INBOUND_MODE = stringPreferencesKey("sing_box_vpn_inbound_mode")
    }

    val vpnInboundSettings: Flow<VpnInboundSettings> = store.data.map(::decodeVpnInboundSettings)

    suspend fun setVpnInboundMode(mode: VpnInboundMode) {
        store.edit { it[SING_BOX_VPN_INBOUND_MODE] = mode.name }
    }

    fun decodeVpnInboundSettings(preferences: Preferences): VpnInboundSettings {
        val legacyCoreTun = preferences[LEGACY_VPN_INBOUND_MODE] == "CORE_TUN"
        val fallback = if (legacyCoreTun) VpnInboundMode.SING_TUN else VpnInboundMode.HEV
        val stored = preferences[SING_BOX_VPN_INBOUND_MODE]
        if (stored in setOf("SING_BOX_SYSTEM", "SING_BOX_MIXED", "SING_BOX_GVISOR")) {
            return VpnInboundSettings(VpnInboundMode.SING_TUN)
        }
        val mode = runCatching { enumValueOf<VpnInboundMode>(stored ?: fallback.name) }
            .getOrDefault(fallback)
        return VpnInboundSettings(mode)
    }
}
