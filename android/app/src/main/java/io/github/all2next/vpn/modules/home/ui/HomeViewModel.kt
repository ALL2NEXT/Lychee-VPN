package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import android.app.Application
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import io.github.all2next.vpn.modules.home.data.IpLarkLookup
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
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
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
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
    subscriptions: SubscriptionSources,
    private val homeSettings: HomeDisplaySettings,
    val skinSettings: StateFlow<SkinSettings>,
    application: Application,
    private val ipLocationLookup: IpWhoLookup = IpWhoLookup()
) : ViewModel() {
    val proxyMode = connection.proxyMode
    val lanInboundSettings = connection.lanInboundSettings
    val cellularWarning = connection.cellularWarning
    val vpnState = connection.vpnState
    val ipAddressDetectionState = connection.ipAddressDetectionState
    private val whoMetadata = MutableStateFlow<Map<String, IpMetadata>>(emptyMap())
    private val larkMetadata = MutableStateFlow<Map<String, IpMetadata>>(emptyMap())
    val originalAndEntryMetadata = whoMetadata.asStateFlow()
    val exitMetadata = larkMetadata.asStateFlow()
    val isHysteriaBandwidthAdapting = connection.isHysteriaBandwidthAdapting
    val currentNode = nodes.currentNode
    val selectedNodeGroupId = nodes.selectedNodeGroupId
    val countryOptions = nodes.countryOptions
    val subscriptionGroups = nodes.subscriptionGroups
    val userSubscriptionGroups = subscriptions.userSubscriptionGroups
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
        viewModelScope.launch {
            val lark = IpWhoLookup(fetch = IpLarkLookup(application)::request)
            collectHomeMetadata(
                ipAddressDetectionState, entrySnapshot, flowOf(IpAddressTestSettings.DEFAULT),
                lark::lookup, larkMetadata, IpAddressProbeSource.IPLARK
            )
        }
    }

    fun setAutoTest(link: Boolean, enabled: Boolean) = homeSettings.setAutoTest(link, enabled)

    private suspend fun runConnectedTests() {
        val options = homeModuleSettings.value
        if (options.autoIpTest) {
            if (options.showEntryTest) connection.refreshEntry()
            if (options.showIpAddressTest) connection.refreshExit()
        }
        val stages = options.automaticStages(
            skinSettings.value.homeTestDisplayStages,
            hasUnlockServices = tests.speedTestSettings.value.unlockTestIds.isNotEmpty()
        )
        if (stages.isEmpty()) return
        combine(isNetworkTesting, isAutoSelecting) { busy, selecting -> busy || selecting }.first { !it }
        if (vpnState.value == VpnState.CONNECTED) tests.startCurrentNodeDataTest(stages)
    }

    fun setProxyMode(mode: ProxyMode) = connection.setProxyMode(mode)

    fun setLanInboundProxyMode(mode: ProxyMode) = connection.setLanInboundProxyMode(mode)

    fun clearCellularWarning() = connection.clearCellularWarning()

    val isAutoSelecting = tests.isAutoSelecting
    private val _selectionMessage = MutableStateFlow<String?>(null)
    val selectionMessage = _selectionMessage.asStateFlow()

    fun clearSelectionMessage() { _selectionMessage.value = null }

    fun connectDirect() {
        if (isAutoSelecting.value) return
        val node = currentNode.value ?: return
        connection.connectDirect(node)
    }

    fun cancelAutoSelection() {
        if (isAutoSelecting.value) tests.cancelTests {}
    }

    fun disconnect() {
        cancelAutoSelection()
        connection.disconnect()
    }

    fun cancelConnection() = connection.cancelConnection()

    fun startCurrentNodeDataTest(stages: List<SpeedTestStage>, includeExit: Boolean = false, includeEntry: Boolean = false) {
        if (includeEntry) connection.refreshEntry()
        if (includeExit) connection.refreshExit()
        if (stages.isEmpty()) return
        if (homeTestNode.value == null) {
            if (!includeExit && !includeEntry) _selectionMessage.value = "请先选择或连接一条线路"
            return
        }
        val runnable = stages.filterNot {
            it == SpeedTestStage.IP_QUALITY && tests.speedTestSettings.value.unlockTestIds.isEmpty()
        }
        if (runnable.isEmpty()) {
            if (!includeExit && !includeEntry) _selectionMessage.value = "请先在测试设置中选择解锁服务"
            return
        }
        tests.startCurrentNodeDataTest(runnable)
    }

    fun connectPreferred(plan: AutoSelectionPlan = AutoSelectionPlan.QUALIFIED) {
        if (isNetworkTesting.value || isAutoSelecting.value) return
        // 从通知栏断开时连接版本可能不变，不能让迟到的优选结果重新拨号。
        val initialState = vpnState.value
        var revision = connection.connectionRevision
        val group = selectedNodeGroupId.value ?: return
        tests.startHomeSpeedTest(
            plan = plan,
            onUnavailable = { _selectionMessage.value = it },
            onConnectBest = { winner ->
                if (vpnState.value != initialState || revision != connection.connectionRevision ||
                    group != selectedNodeGroupId.value) throw CancellationException("线路选择已更改")
                connection.connectTestWinner(winner, revision)
                revision++
                if (connection.connectionRevision != revision) throw CancellationException("连接已被替换")
                try {
                    val state = withTimeoutOrNull(45_000) {
                        vpnState.first { it == VpnState.CONNECTED || it == VpnState.DISCONNECTED }
                    }
                    if (revision != connection.connectionRevision || group != selectedNodeGroupId.value) {
                        throw CancellationException("连接已被替换")
                    }
                    val failure = connection.feedback.value?.takeIf { it.requestId == revision }
                    if (failure?.problem in setOf(ConnectionProblem.CANCELLED, ConnectionProblem.PERMISSION_DENIED,
                            ConnectionProblem.NO_NETWORK)) throw CancellationException("连接已中止")
                    if (state == VpnState.DISCONNECTED && failure == null) {
                        throw CancellationException("连接已从外部断开")
                    }
                    if (state == null) connection.cancelConnection()
                    state == VpnState.CONNECTED && failure == null
                } catch (cancelled: CancellationException) {
                    if (revision == connection.connectionRevision) connection.cancelConnection()
                    throw cancelled
                }
            }
        )
    }

    fun stopCurrentTest() = tests.cancelTests(connection::cancelHysteriaBandwidthAdaptation)

}
