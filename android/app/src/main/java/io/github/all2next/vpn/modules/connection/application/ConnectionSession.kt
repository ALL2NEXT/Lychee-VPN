package io.github.all2next.vpn.modules.connection.application

import io.github.all2next.vpn.modules.connection.session.BoxVpnService
import io.github.all2next.vpn.modules.connection.session.ServiceManager
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*

/** Activity-scoped read view of the Android service's authoritative state. */
internal class ConnectionSession(scope: CoroutineScope) {
    val vpnState = ServiceManager.connection.vpnState

    /** The node owned by the live VPN session, independent of Room refreshes and UI filters. */
    val activeConnectionNode = combine(
        vpnState,
        ServiceManager.connection.currentNode
    ) { state, node ->
        node.takeIf { state != VpnState.DISCONNECTED }
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        ServiceManager.connection.currentNode.value.takeIf {
            vpnState.value != VpnState.DISCONNECTED
        }
    )

    fun activePhysicalNetwork() = BoxVpnService.activePhysicalNetwork()
}
