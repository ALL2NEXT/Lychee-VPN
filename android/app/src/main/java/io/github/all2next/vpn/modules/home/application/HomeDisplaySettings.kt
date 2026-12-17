package io.github.all2next.vpn.modules.home.application

import android.content.Context
import io.github.all2next.vpn.modules.home.data.HomePreferences
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal class HomeDisplaySettings(private val scope: CoroutineScope, context: Context) {
    private val preferences = HomePreferences(context)
    val ipAddressTestSettings = preferences.ipAddressTestSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        IpAddressTestSettings.DEFAULT
    )

    val homeModuleSettings = preferences.homeModuleSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        HomeModuleSettings.DEFAULT
    )

    fun setIpAddressTestSettings(settings: IpAddressTestSettings) {
        scope.launch {
            preferences.setIpAddressTestSettings(settings)
        }
    }

    fun setAutoTest(link: Boolean, enabled: Boolean) {
        scope.launch { preferences.setAutoTest(link, enabled) }
    }

    fun setHomeModuleSettings(settings: HomeModuleSettings) {
        scope.launch {
            preferences.setHomeModuleSettings(settings)
        }
    }
}
