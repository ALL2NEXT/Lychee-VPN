package io.github.all2next.vpn.modules.connection.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.core.engine.EnginePreferences
import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import io.github.all2next.vpn.modules.routing.assembly.RoutingSnapshotReader
import kotlinx.coroutines.flow.first
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import io.github.all2next.vpn.core.platform.configuration.AppConfig
internal class ConnectionPreferences(
    private val context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val PROXY_MODE = stringPreferencesKey("proxy_mode")
        private val LAN_INBOUND_ENABLED = booleanPreferencesKey("lan_inbound_enabled")
        private val LAN_INBOUND_PORT = intPreferencesKey("lan_inbound_port")
        private val LAN_INBOUND_USERNAME = stringPreferencesKey("lan_inbound_username")
        private val LAN_INBOUND_PASSWORD = stringPreferencesKey("lan_inbound_password")
        private val LAN_INBOUND_PROXY_MODE = stringPreferencesKey("lan_inbound_proxy_mode")
        private val HYSTERIA_BANDWIDTH_ENABLED = booleanPreferencesKey("hysteria_bandwidth_enabled")
        private val HYSTERIA_UP_MBPS = intPreferencesKey("hysteria_up_mbps")
        private val HYSTERIA_DOWN_MBPS = intPreferencesKey("hysteria_down_mbps")
    }

    val proxyMode: Flow<ProxyMode> = store.data.map { preferences ->
        val mode = preferences[PROXY_MODE] ?: ProxyMode.SMART.name
        try {
            ProxyMode.valueOf(mode)
        } catch (e: Exception) {
            ProxyMode.SMART
        }
    }

    /** 局域网入站设置默认关闭，避免意外暴露代理端口。 */
    val lanInboundSettings: Flow<LanInboundSettings> = store.data.map { preferences ->
        decodeLanInboundSettings(preferences)
    }

    private fun decodeLanInboundSettings(preferences: Preferences): LanInboundSettings =
        LanInboundSettings(
            enabled = preferences[LAN_INBOUND_ENABLED] ?: false,
            port = (preferences[LAN_INBOUND_PORT] ?: LanInboundSettings.DEFAULT_PORT)
                .coerceIn(1, 65_535),
            username = preferences[LAN_INBOUND_USERNAME]
                ?.trim()
                ?.ifBlank { LanInboundSettings.DEFAULT_USERNAME }
                ?: LanInboundSettings.DEFAULT_USERNAME,
            password = preferences[LAN_INBOUND_PASSWORD].orEmpty(),
            // 旧版本两个入口共用模式，首次独立设置前保留原有行为。
            proxyMode = enumValueOrDefault(
                preferences[LAN_INBOUND_PROXY_MODE],
                enumValueOrDefault(preferences[PROXY_MODE], ProxyMode.SMART)
            )
        )

    private inline fun <reified T : Enum<T>> enumValueOrDefault(
        value: String?,
        default: T
    ): T = runCatching { enumValueOf<T>(value ?: default.name) }.getOrDefault(default)

    suspend fun setProxyMode(mode: ProxyMode) {
        store.edit { preferences ->
            if (preferences[LAN_INBOUND_PROXY_MODE] == null) {
                // 修改本机模式前固定旧的共享模式，之后两个入口互不联动。
                preferences[LAN_INBOUND_PROXY_MODE] =
                    enumValueOrDefault(preferences[PROXY_MODE], ProxyMode.SMART).name
            }
            preferences[PROXY_MODE] = mode.name
        }
    }

    suspend fun setLanInboundProxyMode(mode: ProxyMode) {
        store.edit { preferences ->
            preferences[LAN_INBOUND_PROXY_MODE] = mode.name
        }
    }

    suspend fun setLanInboundEnabled(enabled: Boolean) {
        store.edit { preferences ->
            preferences[LAN_INBOUND_ENABLED] = enabled
            if (enabled && preferences[LAN_INBOUND_PASSWORD].isNullOrBlank()) {
                // 首次开启时生成随机密码，并持久化到设置中供局域网设备使用。
                preferences[LAN_INBOUND_PASSWORD] = UUID.randomUUID()
                    .toString()
                    .replace("-", "")
                    .take(12)
            }
        }
    }

    suspend fun setLanInboundDetails(
        port: Int,
        username: String,
        password: String
    ) {
        store.edit { preferences ->
            preferences[LAN_INBOUND_PORT] = port.coerceIn(1, 65_535)
            preferences[LAN_INBOUND_USERNAME] = username.trim().ifBlank {
                LanInboundSettings.DEFAULT_USERNAME
            }
            if (password.isNotBlank()) {
                preferences[LAN_INBOUND_PASSWORD] = password
            }
        }
    }

    val hysteriaBandwidthEnabled: Flow<Boolean> = store.data.map { preferences ->
        preferences[HYSTERIA_BANDWIDTH_ENABLED] ?: AppConfig.HYSTERIA_BANDWIDTH_ENABLED
    }

    val hysteriaUpMbps: Flow<Int> = store.data.map { preferences ->
        if (preferences[HYSTERIA_BANDWIDTH_ENABLED] == false) {
            0
        } else {
            (preferences[HYSTERIA_UP_MBPS] ?: AppConfig.HYSTERIA_UP_MBPS)
                .coerceIn(0, 100_000)
        }
    }

    suspend fun setHysteriaBandwidthEnabled(enabled: Boolean) {
        store.edit { preferences ->
            preferences[HYSTERIA_BANDWIDTH_ENABLED] = enabled
        }
    }

    suspend fun setHysteriaUpMbps(value: Int) {
        store.edit { preferences ->
            preferences[HYSTERIA_UP_MBPS] = value.coerceIn(0, 100_000)
        }
    }

    val hysteriaDownMbps: Flow<Int> = store.data.map { preferences ->
        if (preferences[HYSTERIA_BANDWIDTH_ENABLED] == false) {
            0
        } else {
            (preferences[HYSTERIA_DOWN_MBPS] ?: AppConfig.HYSTERIA_DOWN_MBPS)
                .coerceIn(0, 100_000)
        }
    }

    suspend fun setHysteriaDownMbps(value: Int) {
        store.edit { preferences ->
            preferences[HYSTERIA_DOWN_MBPS] = value.coerceIn(0, 100_000)
        }
    }

    suspend fun getVpnRuntimeSettings(): VpnRuntimeSettings {
        val preferences = store.data.first()
        val mode = enumValueOrDefault(preferences[PROXY_MODE], ProxyMode.SMART)
        val hysteriaBandwidthEnabled = preferences[HYSTERIA_BANDWIDTH_ENABLED]
            ?: AppConfig.HYSTERIA_BANDWIDTH_ENABLED
        val routing = RoutingSnapshotReader(context).read(preferences, mode)
        val engine = EnginePreferences(context)
        return VpnRuntimeSettings(
            proxyMode = mode,
            ipFamilySettings = routing.ipFamily,
            // 关闭 Hy2 带宽参数时必须向所有核心都传 0，避免运行时仍启用 Brutal。
            hysteriaUpMbps = if (hysteriaBandwidthEnabled) {
                (preferences[HYSTERIA_UP_MBPS]
                    ?: AppConfig.HYSTERIA_UP_MBPS).coerceAtLeast(0)
            } else {
                0
            },
            hysteriaDownMbps = if (hysteriaBandwidthEnabled) {
                (preferences[HYSTERIA_DOWN_MBPS]
                    ?: AppConfig.HYSTERIA_DOWN_MBPS).coerceAtLeast(0)
            } else {
                0
            },
            lanInbound = decodeLanInboundSettings(preferences),
            dnsSettings = routing.dns,
            // VPN 启动时原子读取当前模式对应的规则与应用范围。
            smartRoutingSettings = routing.routing,
            perAppInboundSettings = routing.perApp,
            vpnInboundSettings = engine.decodeVpnInboundSettings(preferences),
            policy = io.github.all2next.vpn.modules.node.assembly.readPolicySnapshot(preferences)
        )
    }
}
