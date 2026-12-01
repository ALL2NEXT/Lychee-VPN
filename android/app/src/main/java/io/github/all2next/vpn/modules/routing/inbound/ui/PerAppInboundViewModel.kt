package io.github.all2next.vpn.modules.routing.inbound.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.routing.inbound.application.PerAppInboundController
import io.github.all2next.vpn.shared.model.ProxyMode

internal class PerAppInboundViewModel(
    application: Application,
    isOfflineMode: () -> Boolean,
    restartVpnIfConnected: suspend (ProxyMode) -> Unit
) : AndroidViewModel(application) {
    val controller = PerAppInboundController(
        application, viewModelScope, isOfflineMode, restartVpnIfConnected
    )
}
