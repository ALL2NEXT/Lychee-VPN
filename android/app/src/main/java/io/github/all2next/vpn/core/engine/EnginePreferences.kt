package io.github.all2next.vpn.core.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.ProxyCore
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
        private val XRAY_VPN_INBOUND_MODE = stringPreferencesKey("xray_vpn_inbound_mode")
    }

    val vpnInboundSettings: Flow<VpnInboundSettings> = store.data.map(::decodeVpnInboundSettings)

    suspend fun setVpnInboundMode(core: ProxyCore, mode: VpnInboundMode) {
        require(mode.supports(core)) { "该入站模式不适用于此核心" }
        store.edit { it[vpnInboundKey(core)] = mode.name }
    }

    private fun vpnInboundKey(core: ProxyCore) = when (core) {
        ProxyCore.SING_BOX -> SING_BOX_VPN_INBOUND_MODE
        ProxyCore.XRAY -> XRAY_VPN_INBOUND_MODE
    }

    fun decodeVpnInboundSettings(preferences: Preferences): VpnInboundSettings {
        val legacyCoreTun = preferences[LEGACY_VPN_INBOUND_MODE] == "CORE_TUN"
        fun modeFor(core: ProxyCore, nativeMode: VpnInboundMode): VpnInboundMode {
            val fallback = if (legacyCoreTun) nativeMode else VpnInboundMode.HEV
            val stored = preferences[vpnInboundKey(core)]
            if (core == ProxyCore.SING_BOX) {
                when (stored) {
                    "SING_BOX_SYSTEM", "SING_BOX_MIXED", "SING_BOX_GVISOR" -> return VpnInboundMode.SING_TUN
                }
            }
            return enumValueOrDefault(stored, fallback)
                .takeIf { it.supports(core) } ?: fallback
        }
        return VpnInboundSettings(
            singBox = modeFor(ProxyCore.SING_BOX, VpnInboundMode.SING_TUN),
            xray = modeFor(ProxyCore.XRAY, VpnInboundMode.XRAY_TUN)
        )
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(
        value: String?,
        default: T
    ): T = runCatching { enumValueOf<T>(value ?: default.name) }.getOrDefault(default)
}
