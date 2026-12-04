package io.github.all2next.vpn.modules.settings.data

import androidx.datastore.preferences.core.*
import org.json.JSONArray
import org.json.JSONObject
import io.github.all2next.vpn.shared.model.HomeNavigationStyle
import io.github.all2next.vpn.shared.model.HomeIconMotionEffect
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SkinThemeMode
import io.github.all2next.vpn.shared.model.SpeedTestStage

internal val SKIN_SETTINGS_JSON = stringPreferencesKey("skin_settings_json")

internal object SkinSettingsCodec {
    internal fun normalizeSkinColor(argb: Long): Long {
        return 0xFF000000L or (argb and 0x00FFFFFFL)
    }

    internal fun decodeSkinSettings(preferences: Preferences): SkinSettings {
        val storedSettings = preferences[SKIN_SETTINGS_JSON]
            ?.takeIf(String::isNotBlank)
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (storedSettings != null) {
            val defaults = SkinSettings()
            fun optionalPath(key: String): String? = storedSettings.optString(key)
                .takeIf { it.isNotBlank() && it != JSONObject.NULL.toString() }

            return SkinSettings(
                baseColorArgb = normalizeSkinColor(
                    storedSettings.optLong("baseColorArgb", defaults.baseColorArgb)
                ),
                themeMode = SkinThemeMode.fromStorage(
                    storedSettings.optString("themeMode").takeIf(String::isNotBlank)
                ),
                navigationStyle = HomeNavigationStyle.fromStorage(
                    storedSettings.optString("navigationStyle").takeIf(String::isNotBlank)
                ),
                monetEnabled = storedSettings.optBoolean("monetEnabled", defaults.monetEnabled),
                homeDisconnectedImagePath = optionalPath("homeDisconnectedImagePath"),
                homeConnectingImagePath = optionalPath("homeConnectingImagePath"),
                homeDisconnectingImagePath = optionalPath("homeDisconnectingImagePath"),
                homeConnectedImagePath = optionalPath("homeConnectedImagePath"),
                homeDisconnectedIconEffect = HomeIconMotionEffect.fromStorage(
                    storedSettings.optString(
                        "homeDisconnectedIconEffect",
                        defaults.homeDisconnectedIconEffect.storageName
                    ).takeIf(String::isNotBlank)
                ),
                homeConnectingIconEffect = HomeIconMotionEffect.fromStorage(
                    storedSettings.optString(
                        "homeConnectingIconEffect",
                        defaults.homeConnectingIconEffect.storageName
                    ).takeIf(String::isNotBlank)
                ),
                homeDisconnectingIconEffect = HomeIconMotionEffect.fromStorage(
                    storedSettings.optString(
                        "homeDisconnectingIconEffect",
                        defaults.homeDisconnectingIconEffect.storageName
                    ).takeIf(String::isNotBlank)
                ),
                homeConnectedIconEffect = HomeIconMotionEffect.fromStorage(
                    storedSettings.optString(
                        "homeConnectedIconEffect",
                        defaults.homeConnectedIconEffect.storageName
                    ).takeIf(String::isNotBlank)
                ),
                showNodeProtocol = storedSettings.optBoolean(
                    "showNodeProtocol",
                    defaults.showNodeProtocol
                ),
                showNodeSecurity = storedSettings.optBoolean(
                    "showNodeSecurity",
                    defaults.showNodeSecurity
                ),
                showNodeTransport = storedSettings.optBoolean(
                    "showNodeTransport",
                    defaults.showNodeTransport
                ),
                showNodeCore = storedSettings.optBoolean("showNodeCore", defaults.showNodeCore),
                showNodeAddress = storedSettings.optBoolean(
                    "showNodeAddress",
                    defaults.showNodeAddress
                ),
                showNodePort = storedSettings.optBoolean("showNodePort", defaults.showNodePort),
                homeTestDisplayStages = storedSettings.optJSONArray("homeTestDisplayStages")?.let { array ->
                    val storedStages = (0 until array.length()).map { array.optString(it) }.toSet()
                    SpeedTestStage.entries.filter { it.name in storedStages }
                } ?: defaults.homeTestDisplayStages
            )
        }

        return SkinSettings()
    }

    internal fun encodeSkinSettings(settings: SkinSettings): String = JSONObject().apply {
        put("baseColorArgb", normalizeSkinColor(settings.baseColorArgb))
        put("themeMode", settings.themeMode.storageName)
        put("navigationStyle", settings.navigationStyle.storageName)
        put("monetEnabled", settings.monetEnabled)
        settings.homeDisconnectedImagePath?.let { put("homeDisconnectedImagePath", it) }
        settings.homeConnectingImagePath?.let { put("homeConnectingImagePath", it) }
        settings.homeDisconnectingImagePath?.let { put("homeDisconnectingImagePath", it) }
        settings.homeConnectedImagePath?.let { put("homeConnectedImagePath", it) }
        put("homeDisconnectedIconEffect", settings.homeDisconnectedIconEffect.storageName)
        put("homeConnectingIconEffect", settings.homeConnectingIconEffect.storageName)
        put("homeDisconnectingIconEffect", settings.homeDisconnectingIconEffect.storageName)
        put("homeConnectedIconEffect", settings.homeConnectedIconEffect.storageName)
        put("showNodeProtocol", settings.showNodeProtocol)
        put("showNodeSecurity", settings.showNodeSecurity)
        put("showNodeTransport", settings.showNodeTransport)
        put("showNodeCore", settings.showNodeCore)
        put("showNodeAddress", settings.showNodeAddress)
        put("showNodePort", settings.showNodePort)
        put("homeTestDisplayStages", JSONArray(settings.homeTestDisplayStages.map { it.name }))
    }.toString()

}
