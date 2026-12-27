package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.flow.first
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.home.application.HomeDisplaySettings
import io.github.all2next.vpn.modules.home.application.collectHomeMetadata
import io.github.all2next.vpn.modules.home.data.IpWhoLookup
import io.github.all2next.vpn.modules.home.data.IpMetadata
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

internal class HomeViewModel(
    private val connection: ConnectionActions,
    private val nodes: NodeGroups,
    private val tests: NodeTests,
    private val homeSettings: HomeDisplaySettings,
    val skinSettings: StateFlow<SkinSettings>,
    private val ipLocationLookup: IpWhoLookup = IpWhoLookup()
) : ViewModel() {
    val proxyMode = connection.proxyMode
    val lanInboundSettings = connection.lanInboundSettings
    val cellularWarning = connection.cellularWarning
    val vpnState = connection.vpnState
    val ipAddressDetectionState = connection.ipAddressDetectionState
    private val whoMetadata = MutableStateFlow<Map<String, IpMetadata>>(emptyMap())
    val ipMetadata = whoMetadata.asStateFlow()
    val isHysteriaBandwidthAdapting = connection.isHysteriaBandwidthAdapting
    val currentNode = nodes.currentNode
    val policyRuntime = connection.policyRuntime
    val policyPool = nodes.policyPool
    val policySettings = nodes.policySettings

    fun connectPolicy() {
        connection.selectPolicy(policyPool.value.initialSelectors(policySettings.value))
    }
    val homeTestNode = tests.homeTestNode
    val homeMetrics = combine(currentNode, tests.allNodeTestResults) { node, results ->
        node?.let { results[it.id] }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
    val isTesting = tests.isTesting
    val unlockTestState = tests.unlockTestState
    val speedTestProgress = tests.speedTestProgress
    val isNetworkTesting = combine(isTesting, isHysteriaBandwidthAdapting, unlockTestState) {
        testing, adapting, unlock ->
        testing || adapting || unlock.isRunning
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val homeModuleSettings = homeSettings.homeModuleSettings

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val entrySnapshot = homeModuleSettings.map { it.showEntryTest }.distinctUntilChanged()
        .flatMapLatest { if (it) connection.entryDetection else flowOf(IpAddressSnapshot()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, IpAddressSnapshot())

    init {
        viewModelScope.launch {
            vpnState.drop(1).collectLatest { state ->
                if (state == VpnState.CONNECTED) runConnectedTests()
            }
        }
        viewModelScope.launch {
            collectHomeMetadata(
                ipAddressDetectionState, entrySnapshot, flowOf(IpAddressTestSettings.DEFAULT),
                ipLocationLookup::lookup, whoMetadata
            )
        }
    }

    fun setAutoLinkTest(enabled: Boolean) = homeSettings.setAutoLinkTest(enabled)

    private suspend fun runConnectedTests() {
        val options = homeModuleSettings.value
        val stages = options.automaticStages(
            skinSettings.value.homeTestDisplayStages,
            hasUnlockServices = tests.speedTestSettings.value.unlockTestIds.isNotEmpty()
        )
        if (stages.isEmpty()) return
        isNetworkTesting.first { !it }
        if (vpnState.value == VpnState.CONNECTED) tests.startCurrentNodeDataTest(stages)
    }

    fun setProxyMode(mode: ProxyMode) = connection.setProxyMode(mode)

    fun setLanInboundProxyMode(mode: ProxyMode) = connection.setLanInboundProxyMode(mode)

    fun clearCellularWarning() = connection.clearCellularWarning()

    private val _selectionMessage = MutableStateFlow<String?>(null)
    val selectionMessage = _selectionMessage.asStateFlow()

    fun clearSelectionMessage() { _selectionMessage.value = null }

    fun connectDirect() {
        val node = currentNode.value ?: return
        connection.connectDirect(node)
    }

    fun disconnect() = connection.disconnect()

    fun cancelConnection() = connection.cancelConnection()

    fun startCurrentNodeDataTest(stages: List<SpeedTestStage>) {
        if (stages.isEmpty()) return
        if (homeTestNode.value == null) {
            _selectionMessage.value = "请先选择或连接一条线路"
            return
        }
        val runnable = stages.filterNot {
            it == SpeedTestStage.IP_QUALITY && tests.speedTestSettings.value.unlockTestIds.isEmpty()
        }
        if (runnable.isEmpty()) {
            _selectionMessage.value = "请先在测试基础参数中选择解锁服务"
            return
        }
        tests.startCurrentNodeDataTest(runnable)
    }

    fun stopCurrentTest() = tests.cancelTests(connection::cancelHysteriaBandwidthAdaptation)

}
