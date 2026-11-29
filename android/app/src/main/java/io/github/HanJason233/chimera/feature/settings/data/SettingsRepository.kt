package io.github.HanJason233.chimera.feature.settings.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.HanJason233.chimera.core.datastore.settingsDataStore
import io.github.HanJason233.chimera.core.engine.VpnRuntimeSettings
import io.github.HanJason233.chimera.shared.model.BandwidthTestTargets
import io.github.HanJason233.chimera.shared.model.HomeModuleSettings
import io.github.HanJason233.chimera.shared.model.IPv6RoutingMode
import io.github.HanJason233.chimera.shared.model.IpAddressFamily
import io.github.HanJason233.chimera.shared.model.IpAddressProbeSource
import io.github.HanJason233.chimera.shared.model.IpAddressTestSettings
import io.github.HanJason233.chimera.shared.model.IpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.LanInboundSettings
import io.github.HanJason233.chimera.shared.model.ManualGroupTestStage
import io.github.HanJason233.chimera.shared.model.NodeGroupKey
import io.github.HanJason233.chimera.shared.model.NodeGroupingMode
import io.github.HanJason233.chimera.shared.model.NodeTestResultDisplaySelection
import io.github.HanJason233.chimera.shared.model.NodeType
import io.github.HanJason233.chimera.shared.model.PerAppInboundSettings
import io.github.HanJason233.chimera.shared.model.ProtocolCoreSettings
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.shared.model.ProxyMode
import io.github.HanJason233.chimera.shared.model.RegionLookupMethod
import io.github.HanJason233.chimera.shared.model.SkinSettings
import io.github.HanJason233.chimera.shared.model.SpeedTestSettings
import io.github.HanJason233.chimera.shared.model.VpnInboundMode
import io.github.HanJason233.chimera.shared.model.VpnInboundSettings
import io.github.HanJason233.chimera.shared.model.toIpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.toLegacyIPv6RoutingMode
import io.github.HanJason233.chimera.shared.util.CountryCodeResolver
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class SettingsRepository(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    internal val routing = RoutingPreferences(context, store)
    internal val failover = FailoverPreferences(store)
    internal val subscriptions = SubscriptionPreferences(store)
    companion object {
        const val DEFAULT_SERVICE_REQUEST_TIMEOUT_MS = 25_000L
        private const val MIN_SERVICE_REQUEST_TIMEOUT_MS = 5_000L
        private const val MAX_SERVICE_REQUEST_TIMEOUT_MS = 60_000L

        private val SELECTED_NODE_ID = stringPreferencesKey("selected_node_id")
        private val PROXY_MODE = stringPreferencesKey("proxy_mode")
        private val LEGACY_VPN_INBOUND_MODE = stringPreferencesKey("vpn_inbound_mode")
        private val SING_BOX_VPN_INBOUND_MODE = stringPreferencesKey("sing_box_vpn_inbound_mode")
        private val XRAY_VPN_INBOUND_MODE = stringPreferencesKey("xray_vpn_inbound_mode")
        // Keep these persisted names so the terminology change preserves existing selections.
        private val PER_APP_INBOUND_ENABLED = booleanPreferencesKey("per_app_proxy_enabled")
        private val PER_APP_INBOUND_BYPASS_MODE = booleanPreferencesKey("per_app_proxy_bypass_mode")
        private val PER_APP_INBOUND_PACKAGES = stringSetPreferencesKey("per_app_proxy_packages")
        // 旧版分应用范围作为智能模式配置保留，全局模式另存一份。
        private val GLOBAL_PER_APP_INBOUND_ENABLED = booleanPreferencesKey("global_per_app_proxy_enabled")
        private val GLOBAL_PER_APP_INBOUND_BYPASS_MODE = booleanPreferencesKey("global_per_app_proxy_bypass_mode")
        private val GLOBAL_PER_APP_INBOUND_PACKAGES = stringSetPreferencesKey("global_per_app_proxy_packages")
        private val LAN_INBOUND_ENABLED = booleanPreferencesKey("lan_inbound_enabled")
        private val LAN_INBOUND_PORT = intPreferencesKey("lan_inbound_port")
        private val LAN_INBOUND_USERNAME = stringPreferencesKey("lan_inbound_username")
        private val LAN_INBOUND_PASSWORD = stringPreferencesKey("lan_inbound_password")
        private val LAN_INBOUND_PROXY_MODE = stringPreferencesKey("lan_inbound_proxy_mode")
        private val LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED =
            booleanPreferencesKey("manual_ip_address_test_panel_enabled")


        // 旧版模式仅用于兼容读取，并迁移到新的地址族设置。
        private val LEGACY_IPV6_ROUTING_MODE = stringPreferencesKey("ipv6_routing_mode")
        private val IPV4_ROUTING_ENABLED = booleanPreferencesKey("ipv4_routing_enabled")
        private val IPV6_ROUTING_ENABLED = booleanPreferencesKey("ipv6_routing_enabled")
        private val IP_ROUTING_PREFERRED_FAMILY = stringPreferencesKey("ip_routing_preferred_family")


        // 自动化测试设置
        private val SELECTED_SUBSCRIPTION_SOURCE_ID = stringPreferencesKey("selected_subscription_source_id")
        private val SELECTED_COUNTRY_CODE = stringPreferencesKey("selected_country_code")
        private val COUNTRY_GROUPING_SOURCE_IDS =
            stringSetPreferencesKey("country_grouping_source_ids")
        private val WAREHOUSE_GROUPING_COUNTRY_CODES =
            stringSetPreferencesKey("warehouse_grouping_country_codes")
        private val NODE_GROUPING_MODE = stringPreferencesKey("node_grouping_mode")
        private val SELECTED_NODE_GROUP_ID = stringPreferencesKey("selected_node_group_id")
        private val NODE_LIST_TEST_RESULT_STAGE = stringPreferencesKey("node_list_test_result_stage")
        private val NODE_LIST_TEST_RUN_STARTED_AT = longPreferencesKey("node_list_test_run_started_at")
        private val NODE_LIST_TEST_RESULT_NODE_IDS =
            stringSetPreferencesKey("node_list_test_result_node_ids")
        private val TCPING_TEST_TIMEOUT_MS = longPreferencesKey("tcping_test_timeout_ms")
        // 请求超时保存在本机，首次获取后台配置时也能读取。
        private val SERVICE_REQUEST_TIMEOUT_MS = longPreferencesKey("service_request_timeout_ms")
        internal val SPEED_TEST_DOWNLOAD_URL = stringPreferencesKey("speed_test_download_url")
        private val SPEED_TEST_DURATION_MS = longPreferencesKey("speed_test_duration_ms")
        private val TCPING_CONCURRENCY = intPreferencesKey("tcping_concurrency")
        private val BANDWIDTH_TEST_CONCURRENCY = intPreferencesKey("bandwidth_test_concurrency")
        private val REGION_LOOKUP_METHODS = stringPreferencesKey("region_lookup_methods")
        private val HYSTERIA_BANDWIDTH_ENABLED = booleanPreferencesKey("hysteria_bandwidth_enabled")
        private val HYSTERIA_UP_MBPS = intPreferencesKey("hysteria_up_mbps")
        private val HYSTERIA_DOWN_MBPS = intPreferencesKey("hysteria_down_mbps")
        private val CORE_ASSIGNMENTS = stringSetPreferencesKey("protocol_core_assignments")
        internal val SKIN_SETTINGS_JSON = stringPreferencesKey("skin_settings_json")
        internal val HOME_SPEED_TEST_SETTINGS_JSON = stringPreferencesKey("home_speed_test_settings_json")
        internal val GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON =
            stringPreferencesKey("group_manual_speed_test_settings_json")
        private val IP_ADDRESS_TEST_SETTINGS_JSON =
            stringPreferencesKey("ip_address_test_settings_json")
        private val HOME_MODULE_SETTINGS_JSON =
            stringPreferencesKey("home_module_settings_json")

    }

    val selectedNodeId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_NODE_ID]
    }

    /** 统一的当前节点组标识。 */
    val selectedNodeGroupId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_NODE_GROUP_ID]?.takeIf(String::isNotBlank)
    }

    val proxyMode: Flow<ProxyMode> = store.data.map { preferences ->
        val mode = preferences[PROXY_MODE] ?: ProxyMode.SMART.name
        try {
            ProxyMode.valueOf(mode)
        } catch (e: Exception) {
            ProxyMode.SMART
        }
    }

    val perAppInboundSettings: Flow<PerAppInboundSettings> = perAppInboundSettings(ProxyMode.SMART)
    val globalPerAppInboundSettings: Flow<PerAppInboundSettings> = perAppInboundSettings(ProxyMode.GLOBAL)

    /** 按全局/智能模式分别读取 VPN 作用范围。 */
    fun perAppInboundSettings(mode: ProxyMode): Flow<PerAppInboundSettings> = store.data.map { preferences ->
        decodePerAppInboundSettings(preferences, mode)
    }

    val homeSpeedTestSettings: Flow<SpeedTestSettings> = store.data.map { preferences ->
        SpeedTestSettingsCodec.decodeSpeedTestSettings(
            preferences = preferences,
            settingsKey = HOME_SPEED_TEST_SETTINGS_JSON
        )
    }

    val groupManualSpeedTestSettings: Flow<SpeedTestSettings> = store.data.map { preferences ->
        SpeedTestSettingsCodec.decodeSpeedTestSettings(
            preferences = preferences,
            settingsKey = GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON
        )
    }

    /** 节点列表当前展示的测试项和本轮起始时间，进程重启后仍可恢复。 */
    val nodeTestResultDisplaySelection: Flow<NodeTestResultDisplaySelection> =
        store.data.map { preferences ->
            val stage = runCatching {
                ManualGroupTestStage.valueOf(
                    preferences[NODE_LIST_TEST_RESULT_STAGE].orEmpty()
                )
            }.getOrDefault(ManualGroupTestStage.TCPING)
            NodeTestResultDisplaySelection(
                stage = stage,
                runStartedAt = preferences[NODE_LIST_TEST_RUN_STARTED_AT] ?: 0L,
                testedNodeIds = preferences[NODE_LIST_TEST_RESULT_NODE_IDS] ?: emptySet()
            )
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

    private fun decodeVpnInboundSettings(preferences: Preferences): VpnInboundSettings {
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

    /** 局域网入站设置默认关闭，避免意外暴露代理端口。 */
    val lanInboundSettings: Flow<LanInboundSettings> = store.data.map { preferences ->
        decodeLanInboundSettings(preferences)
    }

    /** Detection policy and ordered transfer nodes are persisted independently. */
    suspend fun setHomeSpeedTestSettings(settings: SpeedTestSettings) {
        store.edit { preferences ->
            preferences[HOME_SPEED_TEST_SETTINGS_JSON] = SpeedTestSettingsCodec.encodeSpeedTestSettings(settings)
        }
    }

    suspend fun setGroupManualSpeedTestSettings(settings: SpeedTestSettings) {
        store.edit { preferences ->
            preferences[GROUP_MANUAL_SPEED_TEST_SETTINGS_JSON] = SpeedTestSettingsCodec.encodeSpeedTestSettings(settings)
        }
    }

    suspend fun setNodeTestResultDisplaySelection(
        selection: NodeTestResultDisplaySelection
    ) {
        store.edit { preferences ->
            preferences[NODE_LIST_TEST_RESULT_STAGE] = selection.stage.name
            preferences[NODE_LIST_TEST_RUN_STARTED_AT] = selection.runStartedAt
            preferences[NODE_LIST_TEST_RESULT_NODE_IDS] = selection.testedNodeIds
        }
    }

    /** 全局外观配置；旧版多主题数据在首次修改时迁移当前选中的主题。 */
    val skinSettings: Flow<SkinSettings> = store.data.map { preferences ->
        SkinSettingsCodec.decodeSkinSettings(preferences)
    }

    val selectedSubscriptionSourceId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
    }

    /** 地区页选中的国家代码；存在时主页智能测试跨订阅组限定到该地区。 */
    val selectedCountryCode: Flow<String?> = store.data.map { preferences ->
        CountryCodeResolver.normalizeCountryCode(preferences[SELECTED_COUNTRY_CODE])
    }

    /** 仓库源地区筛选；null 表示默认包含全部仓库源。 */
    val countryGroupingSourceIds: Flow<Set<String>?> =
        store.data.map { preferences ->
            preferences[COUNTRY_GROUPING_SOURCE_IDS]?.toSet()
        }

    suspend fun setCountryGroupingSourceIds(sourceIds: Set<String>?) {
        store.edit { preferences ->
            if (sourceIds == null) {
                preferences.remove(COUNTRY_GROUPING_SOURCE_IDS)
            } else {
                preferences[COUNTRY_GROUPING_SOURCE_IDS] = sourceIds.toSet()
            }
        }
    }

    /** 仓库源地区筛选；null 表示默认包含全部地区。 */
    val warehouseGroupingCountryCodes: Flow<Set<String>?> =
        store.data.map { preferences ->
            preferences[WAREHOUSE_GROUPING_COUNTRY_CODES]
                ?.mapNotNull(CountryCodeResolver::normalizeCountryCode)
                ?.toSet()
        }

    suspend fun setWarehouseGroupingCountryCodes(countryCodes: Set<String>?) {
        val normalizedCodes = countryCodes
            ?.mapNotNull(CountryCodeResolver::normalizeCountryCode)
            ?.toSet()
        store.edit { preferences ->
            if (normalizedCodes == null) {
                preferences.remove(WAREHOUSE_GROUPING_COUNTRY_CODES)
            } else {
                preferences[WAREHOUSE_GROUPING_COUNTRY_CODES] = normalizedCodes
            }
        }
    }

    val nodeGroupingMode: Flow<NodeGroupingMode> = store.data.map { preferences ->
        when (preferences[NODE_GROUPING_MODE]) {
            "COUNTRY", "REGION" -> NodeGroupingMode.REGION
            "SUBSCRIPTION", "WAREHOUSE" -> NodeGroupingMode.WAREHOUSE
            else -> NodeGroupingMode.REGION
        }
    }

    /** Reads all settings needed for one VPN start from a single DataStore snapshot. */
    suspend fun getVpnRuntimeSettings(): VpnRuntimeSettings {
        val preferences = store.data.first()
        val mode = enumValueOrDefault(preferences[PROXY_MODE], ProxyMode.SMART)
        val hysteriaBandwidthEnabled = preferences[HYSTERIA_BANDWIDTH_ENABLED]
            ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_BANDWIDTH_ENABLED
        return VpnRuntimeSettings(
            proxyMode = mode,
            ipFamilySettings = decodeIpFamilySettings(preferences),
            // 关闭 Hy2 带宽参数时必须向所有核心都传 0，避免运行时仍启用 Brutal。
            hysteriaUpMbps = if (hysteriaBandwidthEnabled) {
                (preferences[HYSTERIA_UP_MBPS]
                    ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_UP_MBPS).coerceAtLeast(0)
            } else {
                0
            },
            hysteriaDownMbps = if (hysteriaBandwidthEnabled) {
                (preferences[HYSTERIA_DOWN_MBPS]
                    ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_DOWN_MBPS).coerceAtLeast(0)
            } else {
                0
            },
            protocolCoreSettings = decodeProtocolCoreSettings(preferences[CORE_ASSIGNMENTS]),
            lanInbound = decodeLanInboundSettings(preferences),
            dnsSettings = routing.decodeDnsSettings(preferences),
            // VPN 启动时原子读取当前模式对应的规则与应用范围。
            smartRoutingSettings = routing.decodeSmartRoutingSettings(preferences, mode),
            perAppInboundSettings = decodePerAppInboundSettings(preferences, mode),
            vpnInboundSettings = decodeVpnInboundSettings(preferences)
        )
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

    private fun decodePerAppInboundSettings(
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

    val protocolCoreSettings: Flow<ProtocolCoreSettings> = store.data.map { preferences ->
        decodeProtocolCoreSettings(preferences[CORE_ASSIGNMENTS])
    }

    suspend fun setProtocolCore(nodeType: NodeType, core: ProxyCore) {
        require(core in io.github.HanJason233.chimera.core.engine.CoreBackends.registry.availableFor(nodeType))
        store.edit { preferences ->
            val current = decodeProtocolCoreSettings(preferences[CORE_ASSIGNMENTS])
                .assignments.toMutableMap()
            current[nodeType] = core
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
            val selected = runCatching { ProxyCore.valueOf(pair[1]) }.getOrNull() ?: return@mapNotNull null
            type to selected
        }.toMap()
        return ProtocolCoreSettings(assignments = assignments)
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

    suspend fun setSelectedNodeId(nodeId: String?) {
        store.edit { preferences ->
            if (nodeId == null) {
                preferences.remove(SELECTED_NODE_ID)
            } else {
                preferences[SELECTED_NODE_ID] = nodeId
            }
        }
    }

    suspend fun setSelectedNodeGroupId(groupId: String?) {
        store.edit { preferences ->
            if (groupId.isNullOrBlank()) {
                preferences.remove(SELECTED_NODE_GROUP_ID)
            } else {
                preferences[SELECTED_NODE_GROUP_ID] = groupId
            }
        }
    }

    /** 分组和旧筛选字段一次保存，避免观察者读到混合状态。 */
    suspend fun setSelectedNodeGroup(group: NodeGroupKey) {
        store.edit { preferences ->
            if (preferences[SELECTED_NODE_GROUP_ID] != group.value) {
                preferences.remove(SELECTED_NODE_ID)
            }
            preferences[SELECTED_NODE_GROUP_ID] = group.value
            when (group) {
                is NodeGroupKey.Subscription -> {
                    preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = group.sourceId
                    preferences.remove(SELECTED_COUNTRY_CODE)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Imported -> {
                    preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
                    preferences.remove(SELECTED_COUNTRY_CODE)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Country -> {
                    preferences[SELECTED_COUNTRY_CODE] = group.countryCode
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.REGION.name
                }
            }
        }
    }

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

    suspend fun updateSkinSettings(update: (SkinSettings) -> SkinSettings) {
        store.edit { preferences ->
            val settings = update(SkinSettingsCodec.decodeSkinSettings(preferences))
            val normalizedSettings = settings.copy(
                baseColorArgb = SkinSettingsCodec.normalizeSkinColor(settings.baseColorArgb)
            )
            preferences[SKIN_SETTINGS_JSON] = SkinSettingsCodec.encodeSkinSettings(normalizedSettings)
        }
    }

    /** 注销账户时清除全部本地设置。 */
    suspend fun clearAll() {
        store.edit { preferences ->
            preferences.clear()
        }
    }

    val ipFamilySettings: Flow<IpFamilyRoutingSettings> = store.data.map(::decodeIpFamilySettings)

    val ipAddressTestSettings: Flow<IpAddressTestSettings> = store.data.map(::decodeIpAddressTestSettings)
    val homeModuleSettings: Flow<HomeModuleSettings> = store.data.map(::decodeHomeModuleSettings)

    suspend fun setIpAddressTestSettings(settings: IpAddressTestSettings) {
        store.edit { preferences ->
            // 写入新版检测设置前，先把旧版面板开关迁移到首页模块配置。
            if (HOME_MODULE_SETTINGS_JSON !in preferences) {
                preferences[HOME_MODULE_SETTINGS_JSON] =
                    encodeHomeModuleSettings(decodeHomeModuleSettings(preferences))
            }
            val normalized = settings.normalized()
            preferences[IP_ADDRESS_TEST_SETTINGS_JSON] = encodeIpAddressTestSettings(normalized)
            preferences.remove(LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED)
        }
    }

    suspend fun setHomeModuleSettings(settings: HomeModuleSettings) {
        store.edit { preferences ->
            preferences[HOME_MODULE_SETTINGS_JSON] = encodeHomeModuleSettings(settings)
            preferences.remove(LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED)
        }
    }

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

    private fun decodeIpFamilySettings(preferences: Preferences): IpFamilyRoutingSettings {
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

    private fun decodeIpAddressTestSettings(preferences: Preferences): IpAddressTestSettings {
        val defaults = IpAddressTestSettings.DEFAULT
        val json = runCatching {
            JSONObject(preferences[IP_ADDRESS_TEST_SETTINGS_JSON].orEmpty())
        }.getOrNull() ?: return defaults
        val enabledSources = json.optJSONArray("enabledProbeSources")?.let { array ->
            buildSet {
                for (index in 0 until array.length()) {
                    runCatching { IpAddressProbeSource.valueOf(array.optString(index)) }
                        .getOrNull()
                        ?.let(::add)
                }
            }
        } ?: defaults.enabledProbeSources
        return IpAddressTestSettings(
            ipv4Enabled = json.optBoolean("ipv4Enabled", defaults.ipv4Enabled),
            ipv6Enabled = json.optBoolean("ipv6Enabled", defaults.ipv6Enabled),
            enabledProbeSources = enabledSources,
            timeoutSeconds = json.optInt("timeoutSeconds", defaults.timeoutSeconds)
        ).normalized()
    }

    private fun encodeIpAddressTestSettings(settings: IpAddressTestSettings): String =
        JSONObject().apply {
            put("ipv4Enabled", settings.ipv4Enabled)
            put("ipv6Enabled", settings.ipv6Enabled)
            put("enabledProbeSources", JSONArray().apply {
                IpAddressProbeSource.entries
                    .filter(settings.enabledProbeSources::contains)
                    .forEach { put(it.name) }
            })
            put("timeoutSeconds", settings.timeoutSeconds)
        }.toString()

    private fun decodeHomeModuleSettings(preferences: Preferences): HomeModuleSettings {
        val legacyIpPanelVisible = runCatching {
            JSONObject(preferences[IP_ADDRESS_TEST_SETTINGS_JSON].orEmpty())
                .optBoolean(
                    "showOnHome",
                    preferences[LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED]
                        ?: HomeModuleSettings.DEFAULT.showIpAddressTest
                )
        }.getOrElse {
            preferences[LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED]
                ?: HomeModuleSettings.DEFAULT.showIpAddressTest
        }
        val defaults = HomeModuleSettings.DEFAULT.copy(showIpAddressTest = legacyIpPanelVisible)
        val json = runCatching {
            JSONObject(preferences[HOME_MODULE_SETTINGS_JSON].orEmpty())
        }.getOrNull() ?: return defaults
        return HomeModuleSettings(
            showIpAddressTest = json.optBoolean("showIpAddressTest", defaults.showIpAddressTest),
            showSelectedGroup = json.optBoolean("showSelectedGroup", defaults.showSelectedGroup),
            showSelectedNode = json.optBoolean("showSelectedNode", defaults.showSelectedNode)
        )
    }

    private fun encodeHomeModuleSettings(settings: HomeModuleSettings): String =
        JSONObject().apply {
            put("showIpAddressTest", settings.showIpAddressTest)
            put("showSelectedGroup", settings.showSelectedGroup)
            put("showSelectedNode", settings.showSelectedNode)
        }.toString()

    val tcpingTestTimeoutMs: Flow<Long> = store.data.map { preferences ->
        (preferences[TCPING_TEST_TIMEOUT_MS] ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.TCPING_TEST_TIMEOUT).coerceAtLeast(500L)
    }

    val serviceRequestTimeoutMs: Flow<Long> = store.data.map { preferences ->
        (preferences[SERVICE_REQUEST_TIMEOUT_MS] ?: DEFAULT_SERVICE_REQUEST_TIMEOUT_MS)
            .coerceIn(MIN_SERVICE_REQUEST_TIMEOUT_MS, MAX_SERVICE_REQUEST_TIMEOUT_MS)
    }

    /** 地区组查询规则按卡片顺序保存在本机。 */
    val regionLookupMethods: Flow<List<RegionLookupMethod>> = store.data.map { preferences ->
        if (preferences.contains(REGION_LOOKUP_METHODS)) {
            decodeRegionLookupMethods(preferences[REGION_LOOKUP_METHODS].orEmpty())
        } else {
            RegionLookupMethod.defaultRules
        }
    }

    suspend fun setRegionLookupMethods(methods: List<RegionLookupMethod>) {
        val normalizedMethods = methods.distinct()
        store.edit { preferences ->
            preferences[REGION_LOOKUP_METHODS] = normalizedMethods.joinToString(",") {
                it.name
            }
        }
    }

    private fun decodeRegionLookupMethods(serialized: String): List<RegionLookupMethod> =
        serialized.split(',')
            .mapNotNull { value ->
                RegionLookupMethod.entries.firstOrNull { it.name == value }
            }
            .distinct()

    suspend fun setServiceRequestTimeoutMs(value: Long) {
        store.edit { preferences ->
            preferences[SERVICE_REQUEST_TIMEOUT_MS] = value.coerceIn(
                MIN_SERVICE_REQUEST_TIMEOUT_MS,
                MAX_SERVICE_REQUEST_TIMEOUT_MS
            )
        }
    }

    suspend fun setTcpingTestTimeoutMs(value: Long) {
        store.edit { preferences ->
            preferences[TCPING_TEST_TIMEOUT_MS] = value.coerceAtLeast(500L)
        }
    }

    val speedTestDownloadUrl: Flow<String> = store.data.map { preferences ->
        BandwidthTestTargets.normalize(preferences[SPEED_TEST_DOWNLOAD_URL])
            ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.SPEED_TEST_DOWNLOAD_URL
    }

    suspend fun setSpeedTestDownloadUrl(value: String) {
        val normalized = BandwidthTestTargets.normalize(value) ?: return
        store.edit { preferences ->
            preferences[SPEED_TEST_DOWNLOAD_URL] = normalized
        }
    }

    val speedTestDurationMs: Flow<Long> = store.data.map { preferences ->
        (preferences[SPEED_TEST_DURATION_MS]
            ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.AUTO_TEST_BANDWIDTH_DURATION_MS)
            .coerceAtLeast(1_000L)
    }

    suspend fun setSpeedTestDurationMs(value: Long) {
        store.edit { preferences ->
            preferences[SPEED_TEST_DURATION_MS] = value.coerceAtLeast(1_000L)
        }
    }

    val tcpingConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[TCPING_CONCURRENCY] ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.TCPING_CONCURRENCY).coerceIn(1, 128)
    }

    suspend fun setTcpingConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[TCPING_CONCURRENCY] = value.coerceIn(1, 128)
        }
    }

    val bandwidthTestConcurrency: Flow<Int> = store.data.map { preferences ->
        (preferences[BANDWIDTH_TEST_CONCURRENCY]
            ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.BANDWIDTH_TEST_CONCURRENCY).coerceIn(1, 3)
    }

    suspend fun setBandwidthTestConcurrency(value: Int) {
        store.edit { preferences ->
            preferences[BANDWIDTH_TEST_CONCURRENCY] = value.coerceIn(1, 3)
        }
    }

    suspend fun setSelectedSubscriptionSourceId(sourceId: String?) {
        store.edit { preferences ->
            if (sourceId.isNullOrBlank()) {
                preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
            } else {
                preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = sourceId
            }
        }
    }

    suspend fun setSelectedCountryCode(countryCode: String?) {
        val normalizedCode = CountryCodeResolver.normalizeCountryCode(countryCode)
        store.edit { preferences ->
            if (normalizedCode == null) {
                preferences.remove(SELECTED_COUNTRY_CODE)
            } else {
                preferences[SELECTED_COUNTRY_CODE] = normalizedCode
            }
        }
    }

    suspend fun setNodeGroupingMode(mode: NodeGroupingMode) {
        store.edit { preferences ->
            preferences[NODE_GROUPING_MODE] = mode.name
        }
    }

    val hysteriaBandwidthEnabled: Flow<Boolean> = store.data.map { preferences ->
        preferences[HYSTERIA_BANDWIDTH_ENABLED] ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_BANDWIDTH_ENABLED
    }

    val hysteriaUpMbps: Flow<Int> = store.data.map { preferences ->
        if (preferences[HYSTERIA_BANDWIDTH_ENABLED] == false) {
            0
        } else {
            (preferences[HYSTERIA_UP_MBPS] ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_UP_MBPS)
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
            (preferences[HYSTERIA_DOWN_MBPS] ?: io.github.HanJason233.chimera.core.platform.configuration.AppConfig.HYSTERIA_DOWN_MBPS)
                .coerceIn(0, 100_000)
        }
    }

    suspend fun setHysteriaDownMbps(value: Int) {
        store.edit { preferences ->
            preferences[HYSTERIA_DOWN_MBPS] = value.coerceIn(0, 100_000)
        }
    }

}
