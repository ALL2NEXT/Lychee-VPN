package io.github.all2next.vpn.modules.home.data

import io.github.all2next.vpn.shared.model.AsnSource
import io.github.all2next.vpn.shared.model.RegionSource
import io.github.all2next.vpn.shared.model.IpLookupSettings
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

internal class HomePreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED =
            booleanPreferencesKey("manual_ip_address_test_panel_enabled")
        private val IP_ADDRESS_TEST_SETTINGS_JSON =
            stringPreferencesKey("ip_address_test_settings_json")
        private val HOME_MODULE_SETTINGS_JSON =
            stringPreferencesKey("home_module_settings_json")
    }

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

    suspend fun setAutoTest(link: Boolean, enabled: Boolean) {
        store.edit { preferences ->
            val current = decodeHomeModuleSettings(preferences)
            preferences[HOME_MODULE_SETTINGS_JSON] = encodeHomeModuleSettings(
                if (link) current.copy(autoLinkTest = enabled) else current.copy(autoIpTest = enabled)
            )
        }
    }

    suspend fun setHomeModuleSettings(settings: HomeModuleSettings) {
        store.edit { preferences ->
            val current = decodeHomeModuleSettings(preferences)
            preferences[HOME_MODULE_SETTINGS_JSON] = encodeHomeModuleSettings(
                settings.copy(autoLinkTest = current.autoLinkTest, autoIpTest = current.autoIpTest)
            )
            preferences.remove(LEGACY_MANUAL_IP_ADDRESS_TEST_PANEL_ENABLED)
        }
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
        fun <T : Enum<T>> order(array: JSONArray?, entries: List<T>): List<T> = buildList {
            if (array != null) repeat(array.length()) { index ->
                entries.firstOrNull { it.name == array.optString(index) }?.let(::add)
            }
            addAll(entries)
        }.distinct()
        fun lookup(key: String): IpLookupSettings {
            val fields = json.optJSONObject(key) ?: return IpLookupSettings()
            val regionOrder = if (!fields.has("regionOrder") && fields.optString("regionStrategy") == "LOCAL_FIRST") {
                listOf(RegionSource.LOCAL, RegionSource.NAME, RegionSource.REMOTE)
            } else order(fields.optJSONArray("regionOrder"), RegionSource.entries)
            val enabled = fields.optJSONArray("regionSources")?.let { ids ->
                RegionSource.entries.filterTo(mutableSetOf()) { source ->
                    (0 until ids.length()).any { ids.optString(it) == source.name }
                }
            } ?: buildSet {
                // 保留已安装版本中手动关闭的地区来源。
                if (fields.optBoolean("region", true)) {
                    val mode = fields.optString("regionStrategy", "LOCAL")
                    if (mode != "LOCAL") add(RegionSource.NAME)
                    if (mode != "NAME") add(RegionSource.LOCAL)
                    if (fields.optBoolean("regionRemote", true)) add(RegionSource.REMOTE)
                }
            }
            return IpLookupSettings(
                regionOrder = regionOrder,
                asnOrder = order(fields.optJSONArray("asnOrder"), AsnSource.entries),
                regionSources = enabled,
                cdn = fields.optBoolean("cdn", true),
                asn = fields.optBoolean("asn", true),
                preferIpv6 = fields.optBoolean("preferIpv6", false),
                cdnFirst = fields.optBoolean("cdnFirst", true),
                cdnBrand = fields.optBoolean("cdnBrand", true),
                asnLocal = fields.optBoolean("asnLocal", true),
                cloudRanges = fields.optBoolean("cloudRanges", true),
                asnRemote = fields.optBoolean("asnRemote", true)
            )
        }
        return IpAddressTestSettings(
            entry = lookup("entry"),
            exit = lookup("exit"),
            ipv4Enabled = json.optBoolean("ipv4Enabled", defaults.ipv4Enabled),
            ipv6Enabled = json.optBoolean("ipv6Enabled", defaults.ipv6Enabled),
            enabledProbeSources = enabledSources,
            probeOrder = order(json.optJSONArray("probeOrder"), IpAddressProbeSource.entries),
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
            put("probeOrder", JSONArray(settings.probeOrder.map { it.name }))
            put("timeoutSeconds", settings.timeoutSeconds)
            fun encode(fields: IpLookupSettings) = JSONObject()
                .put("regionOrder", JSONArray(fields.regionOrder.map { it.name }))
                .put("regionSources", JSONArray(fields.regionSources.map { it.name }))
                .put("cdn", fields.cdn)
                .put("asn", fields.asn)
                .put("asnOrder", JSONArray(fields.asnOrder.map { it.name }))
                .put("preferIpv6", fields.preferIpv6)
                .put("cdnFirst", fields.cdnFirst)
                .put("cdnBrand", fields.cdnBrand)
                .put("asnLocal", fields.asnLocal)
                .put("cloudRanges", fields.cloudRanges)
                .put("asnRemote", fields.asnRemote)
            put("entry", encode(settings.entry))
            put("exit", encode(settings.exit))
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
            autoLinkTest = json.optBoolean("autoLinkTest", defaults.autoLinkTest),
            autoIpTest = json.optBoolean("autoIpTest", defaults.autoIpTest),
            showEntryTest = json.optBoolean("showEntryTest", defaults.showEntryTest),
            showIpAddressTest = json.optBoolean("showIpAddressTest", defaults.showIpAddressTest),
        )
    }

    private fun encodeHomeModuleSettings(settings: HomeModuleSettings): String =
        JSONObject().apply {
            put("autoLinkTest", settings.autoLinkTest)
            put("autoIpTest", settings.autoIpTest)
            put("showEntryTest", settings.showEntryTest)
            put("showIpAddressTest", settings.showIpAddressTest)
        }.toString()
}
