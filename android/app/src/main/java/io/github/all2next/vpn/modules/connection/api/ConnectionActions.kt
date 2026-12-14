package io.github.all2next.vpn.modules.connection.api

import io.github.all2next.vpn.shared.model.FailoverDetectionSettings
import io.github.all2next.vpn.shared.model.FailoverRuntimeStatus
import io.github.all2next.vpn.shared.model.FailoverSettings
import io.github.all2next.vpn.shared.model.FailoverTransferStrategy
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

internal interface ConnectionActions {
    val cellularWarning: StateFlow<String?>
    val vpnState: StateFlow<VpnState>
    val proxyMode: StateFlow<ProxyMode>
    val vpnInboundSettings: StateFlow<VpnInboundSettings>
    val lanInboundSettings: StateFlow<LanInboundSettings>
    val failoverSettings: StateFlow<FailoverSettings>
    val failoverRuntimeStatus: StateFlow<FailoverRuntimeStatus>
    val hysteriaBandwidthEnabled: StateFlow<Boolean>
    val hysteriaUpMbps: StateFlow<Int>
    val hysteriaDownMbps: StateFlow<Int>
    val isHysteriaBandwidthAdapting: StateFlow<Boolean>
    val protocolCoreSettings: StateFlow<ProtocolCoreSettings>
    val ipAddressDetectionState: StateFlow<IpAddressDetectionState>
    val feedback: StateFlow<ConnectionFeedback?>
    val permissionRequest: StateFlow<Long?>
    val connectionRevision: Long

    fun clearCellularWarning()
    fun connectDirect(node: Node)
    fun disconnect()
    fun cancelConnection()
    fun retryConnection(feedback: ConnectionFeedback)
    fun dismissFeedback(feedback: ConnectionFeedback)
    fun resolveVpnPermission(id: Long, problem: ConnectionProblem?)
    fun refreshOriginalIp()
    val entryDetection: Flow<IpAddressSnapshot>
    fun refreshEntry()
    fun refreshExit()
    fun selectAndConnectNode(node: Node, group: NodeGroupKey)
    fun connectTestWinner(node: Node, expectedRevision: Long)
    fun setProxyMode(mode: ProxyMode)
    fun setProtocolCore(nodeType: NodeType, mode: CoreSelectionMode)
    fun setVpnInboundMode(core: ProxyCore, mode: VpnInboundMode)
    fun setLanInboundEnabled(enabled: Boolean)
    fun setLanInboundDetails(port: Int, username: String, password: String)
    fun setLanInboundProxyMode(mode: ProxyMode)
    fun setFailoverDetection(settings: FailoverDetectionSettings)
    fun setFailoverDetectionEnabled(enabled: Boolean)
    fun setFailoverTransferStrategy(strategy: FailoverTransferStrategy?)
    fun adaptHysteriaBandwidth()
    fun cancelHysteriaBandwidthAdaptation()
    fun setHysteriaBandwidthEnabled(enabled: Boolean)
    fun setHysteriaDownMbps(value: Int)
    fun setHysteriaUpMbps(value: Int)
}
