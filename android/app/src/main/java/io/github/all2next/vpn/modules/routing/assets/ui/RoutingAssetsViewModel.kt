package io.github.all2next.vpn.modules.routing.assets.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.routing.assets.application.RoutingAssetsController

internal class RoutingAssetsViewModel(application: Application) : AndroidViewModel(application) {
    val controller = RoutingAssetsController(application, viewModelScope)
}
