package io.github.all2next.vpn.modules.home.application

import android.content.Context
import io.github.all2next.vpn.modules.home.data.HomePreferences
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class HomeDisplaySettings(private val scope: CoroutineScope, context: Context) {
    private val preferences = HomePreferences(context)
    val homeModuleSettings = preferences.homeModuleSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        HomeModuleSettings.DEFAULT
    )

    val ipAddressVisible = preferences.homeModuleSettings.map { it.showIpAddressTest }.distinctUntilChanged()

    fun setAutoLinkTest(enabled: Boolean) {
        scope.launch { preferences.setAutoLinkTest(enabled) }
    }

    fun setHomeModuleSettings(settings: HomeModuleSettings) {
        scope.launch {
            preferences.setHomeModuleSettings(settings)
        }
    }
}
