package io.github.all2next.vpn.modules.settings.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.SkinSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class AppPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        const val DEFAULT_SERVICE_REQUEST_TIMEOUT_MS = 25_000L
        private const val MIN_SERVICE_REQUEST_TIMEOUT_MS = 5_000L
        private const val MAX_SERVICE_REQUEST_TIMEOUT_MS = 60_000L
        private val SERVICE_REQUEST_TIMEOUT_MS = longPreferencesKey("service_request_timeout_ms")
    }

    /** 全局外观配置；旧版多主题数据在首次修改时迁移当前选中的主题。 */
    val skinSettings: Flow<SkinSettings> = store.data.map { preferences ->
        SkinSettingsCodec.decodeSkinSettings(preferences)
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

    val serviceRequestTimeoutMs: Flow<Long> = store.data.map { preferences ->
        (preferences[SERVICE_REQUEST_TIMEOUT_MS] ?: DEFAULT_SERVICE_REQUEST_TIMEOUT_MS)
            .coerceIn(MIN_SERVICE_REQUEST_TIMEOUT_MS, MAX_SERVICE_REQUEST_TIMEOUT_MS)
    }

    suspend fun setServiceRequestTimeoutMs(value: Long) {
        store.edit { preferences ->
            preferences[SERVICE_REQUEST_TIMEOUT_MS] = value.coerceIn(
                MIN_SERVICE_REQUEST_TIMEOUT_MS,
                MAX_SERVICE_REQUEST_TIMEOUT_MS
            )
        }
    }
}
