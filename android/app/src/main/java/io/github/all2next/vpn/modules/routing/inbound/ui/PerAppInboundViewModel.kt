package io.github.all2next.vpn.modules.routing.inbound.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.routing.inbound.application.PerAppInboundController

internal class PerAppInboundViewModel(
    application: Application,
    isOfflineMode: () -> Boolean,
    restartVpnIfConnected: () -> Unit
) : AndroidViewModel(application) {
    val controller = PerAppInboundController(
        application, viewModelScope, isOfflineMode, restartVpnIfConnected
    )
}
