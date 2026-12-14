package io.github.all2next.vpn.modules.settings.data

import androidx.datastore.preferences.core.*
import org.json.JSONArray
import org.json.JSONObject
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

            return SkinSettings(
                baseColorArgb = normalizeSkinColor(
                    storedSettings.optLong("baseColorArgb", defaults.baseColorArgb)
                ),
                themeMode = SkinThemeMode.fromStorage(
                    storedSettings.optString("themeMode").takeIf(String::isNotBlank)
                ),
                monetEnabled = storedSettings.optBoolean("monetEnabled", defaults.monetEnabled),
                liquidGlassEnabled = storedSettings.optBoolean(
                    "liquidGlassEnabled",
                    defaults.liquidGlassEnabled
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
                    val knownCount = storedSettings.optInt("homeStageCount", 4)
                    SpeedTestStage.entries.filter {
                        it.name in storedStages || (knownCount < 5 && it == SpeedTestStage.PACKET_LOSS)
                    }
                } ?: defaults.homeTestDisplayStages
            )
        }

        return SkinSettings()
    }

    internal fun encodeSkinSettings(settings: SkinSettings): String = JSONObject().apply {
        put("baseColorArgb", normalizeSkinColor(settings.baseColorArgb))
        put("themeMode", settings.themeMode.storageName)
        put("monetEnabled", settings.monetEnabled)
        put("liquidGlassEnabled", settings.liquidGlassEnabled)
        put("showNodeProtocol", settings.showNodeProtocol)
        put("showNodeSecurity", settings.showNodeSecurity)
        put("showNodeTransport", settings.showNodeTransport)
        put("showNodeCore", settings.showNodeCore)
        put("showNodeAddress", settings.showNodeAddress)
        put("showNodePort", settings.showNodePort)
        put("homeStageCount", SpeedTestStage.entries.size)
        put("homeTestDisplayStages", JSONArray(settings.homeTestDisplayStages.map { it.name }))
    }.toString()

}
