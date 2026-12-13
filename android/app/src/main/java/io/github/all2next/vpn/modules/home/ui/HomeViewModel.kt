package io.github.all2next.vpn.modules.home.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.home.application.HomeDisplaySettings
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.IpLocationLookup
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.node.api.LinkTypeTestState
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SkinSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class HomeViewModel(
    private val connection: ConnectionActions,
    private val nodes: NodeGroups,
    private val tests: NodeTests,
    subscriptions: SubscriptionSources,
    homeSettings: HomeDisplaySettings,
    val skinSettings: StateFlow<SkinSettings>,
    private val ipLocationLookup: IpLocationLookup
) : ViewModel() {
    val proxyMode = connection.proxyMode
    val lanInboundSettings = connection.lanInboundSettings
    val cellularWarning = connection.cellularWarning
    val vpnState = connection.vpnState
    val ipAddressDetectionState = connection.ipAddressDetectionState
    private val _ipCountryCodes = MutableStateFlow<Map<String, String>>(emptyMap())
    val ipCountryCodes = _ipCountryCodes.asStateFlow()
    private val countryCache = mutableMapOf<String, String?>()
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
    val isNetworkTesting = combine(isTesting, isHysteriaBandwidthAdapting, unlockTestState, linkTypeTestResult) {
        testing, adapting, unlock, linkType ->
        testing || adapting || unlock.isRunning || linkType.state == LinkTypeTestState.TESTING
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)
    val ipAddressTestSettings = homeSettings.ipAddressTestSettings
    val homeModuleSettings = homeSettings.homeModuleSettings

    init {
        viewModelScope.launch {
            val lookupConcurrency = Semaphore(4)
            ipAddressDetectionState.collectLatest { state ->
                val addresses = mutableListOf<Pair<String, String>>()
                run {
                    listOf(state.before, state.after).forEach { snapshot ->
                        (snapshot.ipv4Results + snapshot.ipv6Results).forEach { result ->
                            val key = result.normalizedAddress ?: return@forEach
                            val address = result.address ?: return@forEach
                            if (addresses.none { cached -> cached.first == key }) addresses.add(key to address)
                        }
                    }
                }
                val lookups = addresses.map { (key, address) ->
                    async(Dispatchers.IO) {
                        val cached = synchronized(countryCache) {
                            if (countryCache.containsKey(key)) Pair(true, countryCache[key])
                            else Pair(false, null)
                        }
                        val country = if (cached.first) cached.second else lookupConcurrency.withPermit {
                            ipLocationLookup.countryCodeForIp(address)
                        }
                        if (country != null) synchronized(countryCache) { countryCache[key] = country }
                        key to country
                    }
                }.awaitAll()
                _ipCountryCodes.value = _ipCountryCodes.value + lookups.mapNotNull { (key, country) ->
                    country?.let { key to it }
                }.toMap()
            }
        }
    }

    fun setProxyMode(mode: ProxyMode) = connection.setProxyMode(mode)

    fun setLanInboundProxyMode(mode: ProxyMode) = connection.setLanInboundProxyMode(mode)

    fun clearCellularWarning() = connection.clearCellularWarning()

    val autoSelect = nodes.autoSelect
    val isAutoSelecting = tests.isAutoSelecting
    private val _selectionMessage = MutableStateFlow<String?>(null)
    val selectionMessage = _selectionMessage.asStateFlow()

    fun clearSelectionMessage() { _selectionMessage.value = null }

    fun setAutoSelect(enabled: Boolean) = nodes.setAutoSelect(enabled)

    fun connect() {
        if (tests.isTesting.value) return
        when (autoSelect.value) {
            true -> startHomeSpeedTest()
            false -> connection.connect()
            null -> return
        }
    }

    fun cancelAutoSelection() {
        if (isAutoSelecting.value) tests.cancelTests {}
    }

    fun disconnect() = connection.disconnect()
    fun cancelConnection() = connection.cancelConnection()

    fun startCurrentNodeDataTest(stages: List<SpeedTestStage>) {
        if (homeTestNode.value == null) {
            _selectionMessage.value = "请先选择或连接一条线路"
            return
        }
        val runnable = stages.filterNot {
            it == SpeedTestStage.IP_QUALITY && tests.speedTestSettings.value.unlockTestIds.isEmpty()
        }
        if (runnable.isEmpty()) {
            _selectionMessage.value = "请先在节点测试中选择解锁服务"
            return
        }
        tests.startCurrentNodeDataTest(runnable)
    }

    private fun startHomeSpeedTest() {
        val revision = connection.connectionRevision
        val group = selectedNodeGroupId.value
        tests.startHomeSpeedTest(
            onUnavailable = { _selectionMessage.value = it },
            onConnectBest = { winner ->
                if (group == selectedNodeGroupId.value && autoSelect.value == true) {
                    connection.connectTestWinner(winner, revision)
                } else {
                    _selectionMessage.value = "线路选择已更改，请重新连接"
                }
            }
        )
    }

    fun forceCancelAllTests() = tests.cancelTests(connection::cancelHysteriaBandwidthAdaptation)

}
