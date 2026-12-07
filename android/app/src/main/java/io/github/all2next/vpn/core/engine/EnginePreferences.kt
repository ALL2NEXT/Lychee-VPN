package io.github.all2next.vpn.core.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal class EnginePreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val LEGACY_VPN_INBOUND_MODE = stringPreferencesKey("vpn_inbound_mode")
        private val SING_BOX_VPN_INBOUND_MODE = stringPreferencesKey("sing_box_vpn_inbound_mode")
        private val XRAY_VPN_INBOUND_MODE = stringPreferencesKey("xray_vpn_inbound_mode")
        private val CORE_ASSIGNMENTS = stringSetPreferencesKey("protocol_core_assignments")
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
        fun modeFor(core: ProxyCore, formerCoreTun: VpnInboundMode): VpnInboundMode {
            val fallback = if (legacyCoreTun) formerCoreTun else VpnInboundMode.HEV
            return enumValueOrDefault(preferences[vpnInboundKey(core)], fallback)
                .takeIf { it.supports(core) } ?: fallback
        }
        return VpnInboundSettings(
            singBox = modeFor(ProxyCore.SING_BOX, VpnInboundMode.SING_BOX_GVISOR),
            xray = modeFor(ProxyCore.XRAY, VpnInboundMode.XRAY_TUN)
        )
    }

    val protocolCoreSettings: Flow<ProtocolCoreSettings> = store.data.map(::decodeProtocolCoreSettings)

    fun decodeProtocolCoreSettings(snapshot: Preferences): ProtocolCoreSettings =
        decodeProtocolCoreSettings(snapshot[CORE_ASSIGNMENTS])

    suspend fun setProtocolCore(nodeType: NodeType, mode: CoreSelectionMode) {
        val availableCores = CoreBackends.registry.availableFor(nodeType)
        require(
            if (mode == CoreSelectionMode.AUTO) availableCores.size > 1
            else mode.core?.let(availableCores::contains) == true
        )
        store.edit { preferences ->
            val current = decodeProtocolCoreSettings(preferences[CORE_ASSIGNMENTS])
                .assignments.toMutableMap()
            current[nodeType] = mode
            preferences[CORE_ASSIGNMENTS] = current.mapTo(mutableSetOf()) { (type, selected) ->
                "${type.protocol}=${selected.name}"
            }
        }
    }

    private fun decodeProtocolCoreSettings(entries: Set<String>?): ProtocolCoreSettings {
        val assignments = entries.orEmpty().mapNotNull { entry ->
            val pair = entry.split('=', limit = 2)
            if (pair.size != 2) return@mapNotNull null
            val type = NodeType.entries.firstOrNull { it.protocol == pair[0] } ?: return@mapNotNull null
            val selected = runCatching { CoreSelectionMode.valueOf(pair[1]) }.getOrNull()
                ?: return@mapNotNull null
            type to selected
        }.toMap()
        return ProtocolCoreSettings(assignments = assignments)
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(
        value: String?,
        default: T
    ): T = runCatching { enumValueOf<T>(value ?: default.name) }.getOrDefault(default)
}
