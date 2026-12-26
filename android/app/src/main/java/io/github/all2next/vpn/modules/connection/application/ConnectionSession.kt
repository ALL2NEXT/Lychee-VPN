package io.github.all2next.vpn.modules.connection.application

import io.github.all2next.vpn.modules.connection.session.ServiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*

/** Activity-scoped read view of the Android service's authoritative state. */
internal class ConnectionSession(scope: CoroutineScope) {
    val runtime = ServiceManager.connection.runtime
    val vpnState = ServiceManager.connection.vpnState

    val activeConnectionNode = runtime.map { it?.exit() }
        .stateIn(scope, SharingStarted.Eagerly, runtime.value?.exit())
}
