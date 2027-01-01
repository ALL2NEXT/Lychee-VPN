package io.github.all2next.vpn.modules.home.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.home.application.HomeDisplaySettings
import io.github.all2next.vpn.modules.home.application.collectHomeMetadata
import io.github.all2next.vpn.modules.home.data.IpMetadata
import io.github.all2next.vpn.modules.home.data.IpQuality
import io.github.all2next.vpn.modules.home.data.IpQualityLookup
import io.github.all2next.vpn.modules.home.data.IpWhoLookup
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class HomeCurrentIp(
    val snapshot: IpAddressSnapshot = IpAddressSnapshot(),
    val address: String? = null,
    val metadata: IpMetadata? = null,
    val quality: IpQuality? = null,
    val qualityLoading: Boolean = false,
)

private data class IpQualityState(
    val address: String? = null,
    val loading: Boolean = false,
    val quality: IpQuality? = null,
)

private fun IpAddressSnapshot.firstAddressProbe(): IpAddressProbeResult? =
    (ipv4Results + ipv6Results).firstOrNull { !it.address.isNullOrBlank() }

internal class HomeViewModel(
    private val connection: ConnectionActions,
    private val nodes: NodeGroups,
    private val tests: NodeTests,
    private val homeSettings: HomeDisplaySettings,
    val skinSettings: StateFlow<SkinSettings>,
    private val ipLocationLookup: IpWhoLookup = IpWhoLookup(),
    private val ipQualityLookup: IpQualityLookup = IpQualityLookup(),
) : ViewModel() {
    val proxyMode = connection.proxyMode
    val lanInboundSettings = connection.lanInboundSettings
    val cellularWarning = connection.cellularWarning
    val vpnState = connection.vpnState
    val connectedSince = connection.connectedSince
    val ipAddressDetectionState = connection.ipAddressDetectionState

    private val whoMetadata = MutableStateFlow<Map<String, IpMetadata>>(emptyMap())
    private val qualityState = MutableStateFlow(IpQualityState())
    private val currentIpSnapshot = combine(ipAddressDetectionState, vpnState) { detection, state ->
        if (state == VpnState.CONNECTED) detection.after else detection.before
    }.stateIn(viewModelScope, SharingStarted.Eagerly, IpAddressSnapshot())
    private val currentIpKey = currentIpSnapshot
        .map { it.firstAddressProbe()?.let { probe -> probe.normalizedAddress ?: probe.address } }
        .distinctUntilChanged()

    val currentIp = combine(
        currentIpSnapshot,
        currentIpKey,
        whoMetadata,
        qualityState,
    ) { snapshot, key, metadata, quality ->
        HomeCurrentIp(
            snapshot = snapshot,
            address = snapshot.firstAddressProbe()?.address,
            metadata = key?.let(metadata::get),
            quality = quality.quality.takeIf { quality.address == key },
            qualityLoading = quality.loading && quality.address == key,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeCurrentIp())

    val isHysteriaBandwidthAdapting = connection.isHysteriaBandwidthAdapting
    val currentNode = nodes.currentNode
    val connectionRuntime = connection.connectionRuntime
    val selectedConnectionPool = nodes.selectedConnectionPool
    val nodeTestResults = tests.allNodeTestResults

    fun testGroupLatency(pool: ConnectionPool) {
        if (isNetworkTesting.value || pool.nodes.isEmpty()) return
        tests.runManualGroupTest(pool.nodes.values.toList(), ManualGroupTestStage.URL_TEST)
    }

    fun selectHomeTarget(target: ConnectionTarget) {
        val state = vpnState.value
        val runtime = connectionRuntime.value
        val pool = when (state) {
            VpnState.DISCONNECTED -> selectedConnectionPool.value
            VpnState.CONNECTED -> runtime?.takeIf { it.reachable }?.pool
            else -> null
        }
        if (pool == null || pool.group != target.group ||
            (target.nodeId != null && pool.nodes.values.none { it.id == target.nodeId })
        ) {
            _selectionMessage.value = "连接状态已变化，请重新选择"
            return
        }
        if (state == VpnState.CONNECTED) {
            connection.switchConnection(target)
        } else {
            viewModelScope.launch {
                try {
                    nodes.saveConnectionTarget(target)
                } catch (_: java.io.IOException) {
                    _selectionMessage.value = "保存节点选择失败，请重试"
                }
            }
        }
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

    init {
        viewModelScope.launch {
            vpnState.drop(1).collectLatest { state ->
                if (state == VpnState.CONNECTED) runConnectedTests()
            }
        }
        viewModelScope.launch {
            collectHomeMetadata(
                ipAddressDetectionState,
                flowOf(IpAddressTestSettings.DEFAULT),
                ipLocationLookup::lookup,
                whoMetadata,
            )
        }
        viewModelScope.launch {
            currentIpKey.collectLatest { address ->
                if (address == null) {
                    qualityState.value = IpQualityState()
                    return@collectLatest
                }
                qualityState.value = IpQualityState(address = address, loading = true)
                qualityState.value = IpQualityState(
                    address = address,
                    quality = ipQualityLookup.lookup(address),
                )
            }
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

    fun toggleConnection() {
        when (vpnState.value) {
            VpnState.DISCONNECTED -> connection.connectCurrent()
            VpnState.PREPARING, VpnState.CONNECTING -> connection.cancelConnection()
            VpnState.CONNECTED -> connection.disconnect()
            VpnState.DISCONNECTING -> Unit
        }
    }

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
            _selectionMessage.value = "请先在“节点测试设置”中选择解锁服务"
            return
        }
        tests.startCurrentNodeDataTest(runnable)
    }

    fun stopCurrentTest() = tests.cancelTests(connection::cancelHysteriaBandwidthAdaptation)
}
