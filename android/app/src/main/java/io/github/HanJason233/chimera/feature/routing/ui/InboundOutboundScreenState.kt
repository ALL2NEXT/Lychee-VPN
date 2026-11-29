package io.github.HanJason233.chimera.feature.routing.ui

import io.github.HanJason233.chimera.shared.model.SubscriptionGroup
import io.github.HanJason233.chimera.feature.node.grouping.model.CountryOption
import io.github.HanJason233.chimera.shared.model.FailoverDetectionSettings
import io.github.HanJason233.chimera.shared.model.FailoverRuntimeStatus
import io.github.HanJason233.chimera.shared.model.FailoverSettings
import io.github.HanJason233.chimera.shared.model.FailoverTransferStrategy
import io.github.HanJason233.chimera.shared.model.LanInboundSettings
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.NodeGroupSummary
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.shared.model.VpnInboundMode
import io.github.HanJason233.chimera.shared.model.VpnInboundSettings
import io.github.HanJason233.chimera.shared.model.VpnState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

internal interface InboundOutboundScreenState {
    val vpnState: StateFlow<VpnState>
    val vpnInboundSettings: StateFlow<VpnInboundSettings>
    val lanInboundSettings: StateFlow<LanInboundSettings>
    val failoverSettings: StateFlow<FailoverSettings>
    val failoverRuntimeStatus: StateFlow<FailoverRuntimeStatus>
    val hysteriaBandwidthEnabled: StateFlow<Boolean>
    val isHysteriaBandwidthAdapting: StateFlow<Boolean>
    val hysteriaUpMbps: StateFlow<Int>
    val hysteriaDownMbps: StateFlow<Int>
    val currentNode: StateFlow<Node?>
    val allWarehouseNodes: StateFlow<List<Node>>
    val subscriptionGroups: StateFlow<List<SubscriptionGroup>>
    val userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>
    val countryOptions: StateFlow<List<CountryOption>>

    fun setVpnInboundMode(core: ProxyCore, mode: VpnInboundMode)
    fun setLanInboundEnabled(enabled: Boolean)
    fun setLanInboundDetails(port: Int, username: String, password: String)
    fun setFailoverDetection(settings: FailoverDetectionSettings)
    fun setFailoverDetectionEnabled(enabled: Boolean)
    fun setFailoverTransferStrategy(strategy: FailoverTransferStrategy?)
    fun adaptHysteriaBandwidth()
    fun setHysteriaBandwidthEnabled(enabled: Boolean)
    fun setHysteriaDownMbps(value: Int)
    fun setHysteriaUpMbps(value: Int)
    fun observeFailoverTargetGroupNodes(groupId: String): Flow<List<Node>>
}
