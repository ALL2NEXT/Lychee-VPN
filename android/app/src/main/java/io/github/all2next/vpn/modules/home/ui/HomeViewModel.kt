package io.github.all2next.vpn.modules.home.ui

import androidx.lifecycle.ViewModel
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.home.application.HomeDisplaySettings
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.flow.StateFlow

internal class HomeViewModel(
    private val connection: ConnectionActions,
    nodes: NodeGroups,
    private val tests: NodeTests,
    subscriptions: SubscriptionSources,
    homeSettings: HomeDisplaySettings,
    val skinSettings: StateFlow<SkinSettings>
) : ViewModel() {
    val proxyMode = connection.proxyMode
    val lanInboundSettings = connection.lanInboundSettings
    val cellularWarning = connection.cellularWarning
    val vpnState = connection.vpnState
    val ipAddressDetectionState = connection.ipAddressDetectionState
    val isHysteriaBandwidthAdapting = connection.isHysteriaBandwidthAdapting
    val currentNode = nodes.currentNode
    val selectedNodeGroupId = nodes.selectedNodeGroupId
    val countryOptions = nodes.countryOptions
    val subscriptionGroups = nodes.subscriptionGroups
    val userSubscriptionGroups = subscriptions.userSubscriptionGroups
    val homeTestNode = tests.homeTestNode
    val isTesting = tests.isTesting
    val unlockTestState = tests.unlockTestState
    val linkTypeTestResult = tests.linkTypeTestResult
    val speedTestProgress = tests.speedTestProgress
    val ipAddressTestSettings = homeSettings.ipAddressTestSettings
    val homeModuleSettings = homeSettings.homeModuleSettings

    fun setProxyMode(mode: ProxyMode) = connection.setProxyMode(mode)

    fun setLanInboundProxyMode(mode: ProxyMode) = connection.setLanInboundProxyMode(mode)

    fun clearCellularWarning() = connection.clearCellularWarning()

    fun toggleVpn() = connection.toggleVpn()

    fun startCurrentNodeDataTest(stages: List<SpeedTestStage>) = tests.startCurrentNodeDataTest(stages)

    fun startHomeSpeedTest() =
        tests.startHomeSpeedTest(connection::startSelectedOrFirstConnection, connection::connectTestWinner)

    fun forceCancelAllTests() = tests.cancelTests(connection::cancelHysteriaBandwidthAdaptation)

    fun detectCurrentIpAddresses() = connection.detectCurrentIpAddresses(ipAddressTestSettings.value)
}
