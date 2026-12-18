package io.github.all2next.vpn.modules.home.data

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
        val shared = json.optJSONObject("lookup")
        val entry = json.optJSONObject("entry")
        val exit = json.optJSONObject("exit")
        fun previouslyEnabled(fields: JSONObject?): Boolean {
            if (fields == null) return true
            // 旧版明确关闭远程查询时保留该选择，不将本地查询授权扩大到公网。
            val remoteRegion = fields.optJSONArray("regionSources")?.let { sources ->
                (0 until sources.length()).any { sources.optString(it) == "REMOTE" }
            } ?: fields.optBoolean("regionRemote", true)
            val asn = fields.optBoolean("asn", true) && fields.optBoolean("asnRemote", true)
            return (fields.optBoolean("region", true) && remoteRegion) ||
                asn || fields.optBoolean("organization", asn)
        }
        return IpAddressTestSettings(
            ipWhoIsEnabled = if (json.has("ipWhoIsEnabled")) json.optBoolean("ipWhoIsEnabled")
                else if (shared != null) previouslyEnabled(shared)
                else previouslyEnabled(entry) && previouslyEnabled(exit),
            preferIpv6 = json.optBoolean("preferIpv6", shared?.optBoolean("preferIpv6")
                ?: (entry?.optBoolean("preferIpv6") == true || exit?.optBoolean("preferIpv6") == true)),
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
            put("ipWhoIsEnabled", settings.ipWhoIsEnabled)
            put("preferIpv6", settings.preferIpv6)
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
