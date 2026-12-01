package io.github.all2next.vpn.modules.settings.application

import android.content.Context
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.modules.settings.data.AppPreferences
import io.github.all2next.vpn.shared.model.SkinSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class AppSettings(private val context: Context, private val scope: CoroutineScope) {
    private val preferences = AppPreferences(context)
    val requestTimeoutChanges = preferences.serviceRequestTimeoutMs
    val serviceRequestTimeoutMs = requestTimeoutChanges.stateIn(
        scope,
        SharingStarted.Eagerly,
        AppPreferences.DEFAULT_SERVICE_REQUEST_TIMEOUT_MS
    )

    val skinSettings = preferences.skinSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        SkinSettings()
    )

    fun setServiceRequestTimeoutMs(value: Long) {
        scope.launch {
            preferences.setServiceRequestTimeoutMs(value)
        }
    }

    fun updateBackendUrl(value: String): Boolean {
        if (!AppConfig.updateBackendUrl(context, value)) return false
        NetworkClient.reloadBackend()
        return true
    }

    fun updateSkinSettings(update: (SkinSettings) -> SkinSettings) {
        scope.launch {
            preferences.updateSkinSettings(update)
        }
    }
}
