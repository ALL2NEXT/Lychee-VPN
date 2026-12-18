package io.github.all2next.vpn.modules.home.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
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

    val homeModuleSettings: Flow<HomeModuleSettings> = store.data.map(::decodeHomeModuleSettings)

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
