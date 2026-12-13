package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.data.NodeRepository
import android.content.Context
import android.net.Network
import io.github.all2next.vpn.core.network.socks.Socks5HttpProbe
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.node.api.LinkTypeTestResult
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.node.api.SpeedTestProgress
import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.data.NodeTestPreferences
import io.github.all2next.vpn.modules.node.testing.NodeTestCoordinator
import io.github.all2next.vpn.modules.node.testing.NodeTestExecutor
import io.github.all2next.vpn.modules.node.testing.bandwidth.NodeDownloadBandwidthTester
import io.github.all2next.vpn.modules.node.testing.latency.LatencyTester
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.node.api.NodeTestResultDisplaySelection
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class NodeTesting(
    application: Context,
    private val scope: CoroutineScope,
    private val preferences: NodeTestPreferences,
    selection: NodeSelectionPreferences,
    private val resultsStore: NodeTestResultsStore,
    private val repository: NodeRepository,
    currentNodeListSnapshot: suspend () -> List<Node>,
    currentNode: StateFlow<Node?>,
    activeConnectionNode: StateFlow<Node?>,
    private val protocolCoreSettings: StateFlow<ProtocolCoreSettings>,
    private val hysteriaUpMbps: StateFlow<Int>,
    private val hysteriaDownMbps: StateFlow<Int>,
    private val speedTestDownloadUrl: StateFlow<String>,
    private val speedTestDurationMs: StateFlow<Long>,
    activePhysicalNetwork: () -> Network?
) : NodeTests {
    private val latencyTester = LatencyTester()
    private val bandwidthTester = NodeDownloadBandwidthTester(application)

    private val _isTesting = MutableStateFlow(false)
    override val isTesting = _isTesting.asStateFlow()
    /** 仅记录已取得并发执行名额的节点，排队节点不显示测试中。 */
    private val _testingNodeIds = MutableStateFlow<Set<String>>(emptySet())
    override val testingNodeIds = _testingNodeIds.asStateFlow()

    private fun updateNodeTestingState(nodeId: String, testing: Boolean) {
        _testingNodeIds.update { ids -> if (testing) ids + nodeId else ids - nodeId }
    }
    /** 保存当前持有全局测速锁的任务，供首页测试卡片中断。 */
    private val _speedTestProgress = MutableStateFlow<SpeedTestProgress?>(null)
    override val speedTestProgress = _speedTestProgress.asStateFlow()

    private val _unlockTestState = MutableStateFlow(UnlockTestUiState())
    override val unlockTestState = _unlockTestState.asStateFlow()

    private val _linkTypeTestResult = MutableStateFlow(LinkTypeTestResult())
    override val linkTypeTestResult = _linkTypeTestResult.asStateFlow()

    /** 手动排序时使用的最近一次延迟或带宽测试指标。 */
    private val _lastTestResultSortMode = MutableStateFlow(
        NodeTestResultSortMode.TCPING_LATENCY
    )
    override val lastTestResultSortMode = _lastTestResultSortMode.asStateFlow()

    /** 持久化节点列表当前测试项和本轮起始时间，进程重启后继续展示对应结果。 */
    override val nodeTestResultDisplaySelection =
        preferences.nodeTestResultDisplaySelection.stateIn(
            scope,
            SharingStarted.Eagerly,
            NodeTestResultDisplaySelection()
        )

    override val homeSpeedTestSettings = preferences.homeSpeedTestSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        SpeedTestSettings.default()
    )

    override val groupManualSpeedTestSettings = preferences.groupManualSpeedTestSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        SpeedTestSettings.default()
    )

    val tcpingTestTimeoutMs = preferences.tcpingTestTimeoutMs.stateIn(scope, SharingStarted.Eagerly, AppConfig.TCPING_TEST_TIMEOUT)
    val tcpingConcurrency = preferences.tcpingConcurrency.stateIn(scope, SharingStarted.Eagerly, AppConfig.TCPING_CONCURRENCY)
    val bandwidthTestConcurrency = preferences.bandwidthTestConcurrency.stateIn(
        scope,
        SharingStarted.Eagerly,
        AppConfig.BANDWIDTH_TEST_CONCURRENCY
    )

    private val nodeTestExecutor = NodeTestExecutor(
        applicationContext = application.applicationContext,
        resultsStore = resultsStore,
        repository = repository,
        selection = selection,
        activeConnectionNode = activeConnectionNode,
        latencyTester = latencyTester,
        onNodeTestingChanged = ::updateNodeTestingState,
        tcpingConcurrency = tcpingConcurrency,
        tcpingTestTimeoutMs = tcpingTestTimeoutMs,
        hysteriaUpMbps = hysteriaUpMbps,
        hysteriaDownMbps = hysteriaDownMbps,
        protocolCoreSettings = protocolCoreSettings,
        _lastTestResultSortMode = _lastTestResultSortMode
    )
    private val nodeTestCoordinator = NodeTestCoordinator(
        applicationContext = application.applicationContext,
        scope = scope,
        selection = selection,
        resultsStore = resultsStore,
        repository = repository,
        currentNodeListSnapshot = currentNodeListSnapshot,
        activeConnectionNode = activeConnectionNode,
        homeSpeedTestSettings = homeSpeedTestSettings,
        groupManualSpeedTestSettings = groupManualSpeedTestSettings,
        protocolCoreSettings = protocolCoreSettings,
        hysteriaUpMbps = hysteriaUpMbps,
        hysteriaDownMbps = hysteriaDownMbps,
        activePhysicalNetwork = activePhysicalNetwork,
        bandwidthTest = ::testNodeDownloadBandwidthMbps,
        executor = nodeTestExecutor,
        onNodeTestingChanged = ::updateNodeTestingState,
        _isTesting = _isTesting,
        _speedTestProgress = _speedTestProgress,
        _unlockTestState = _unlockTestState,
        _linkTypeTestResult = _linkTypeTestResult,
        _lastTestResultSortMode = _lastTestResultSortMode
    )

    /** 节点列表卡片批量读取每个节点最近一次的独立测试结果。 */
    override val allNodeTestResults = resultsStore.all
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val storedHomeTestResultsForCurrentNode = currentNode.flatMapLatest { node ->
        if (node == null) {
            flowOf(null)
        } else {
            resultsStore.observe(node.id).map { results -> node.id to results }
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val homeTestNodeSelection = storedHomeTestResultsForCurrentNode
        .distinctUntilChangedBy { it?.first }

    /** 首页卡片优先展示独立持久化的测试数据，订阅刷新替换节点时也能保留原结果。 */
    override val homeTestNode = combine(
        currentNode,
        storedHomeTestResultsForCurrentNode
    ) { node, stored ->
        if (node == null) return@combine null
        val results = stored?.takeIf { it.first == node.id }?.second
        node.copy(
            tcpingLatency = results?.tcpingLatency?.takeIf { it >= 0 } ?: node.tcpingLatency,
            urlTestLatency = results?.urlTestLatency?.takeIf { it >= 0 } ?: node.urlTestLatency,
            downloadMbps = results?.downloadMbps?.takeIf { it > 0f } ?: node.downloadMbps
        )
    }.stateIn(scope, SharingStarted.Eagerly, null)


    init {
        scope.launch {
            homeTestNodeSelection.collect { stored ->
                val results = stored?.second
                _linkTypeTestResult.value = results?.linkType
                    ?: LinkTypeTestResult()
                _unlockTestState.value = results?.unlockTests
                    ?: UnlockTestUiState()
            }
        }
    }

    override fun startCurrentNodeDataTest(displayStages: List<SpeedTestStage>) =
        nodeTestCoordinator.startCurrentNodeDataTest(displayStages)

    override val isAutoSelecting = nodeTestCoordinator.isAutoSelecting

    override fun startHomeSpeedTest(onUnavailable: (String) -> Unit, onConnectBest: (Node) -> Unit) =
        nodeTestCoordinator.startHomeSpeedTest(onUnavailable, onConnectBest)

    override fun clearNodeTestResults(
        groupNodes: List<Node>,
        onComplete: (String, Boolean) -> Unit
    ) = nodeTestCoordinator.clearNodeTestResults(groupNodes, onComplete)

    override fun runManualGroupTest(groupNodes: List<Node>, stage: ManualGroupTestStage) {
        val selection = NodeTestResultDisplaySelection(
            stage = stage,
            runStartedAt = System.currentTimeMillis(),
            testedNodeIds = groupNodes.mapTo(mutableSetOf(), Node::id)
        )
        scope.launch {
            val previousSelection = preferences.nodeTestResultDisplaySelection.first()
            resultsStore.backfillLastStage(previousSelection.stage.name)
            preferences.setNodeTestResultDisplaySelection(selection)
            nodeTestCoordinator.runManualGroupTest(groupNodes, stage)
        }
    }

    override fun setHomeSpeedTestSettings(settings: SpeedTestSettings) {
        scope.launch { preferences.setHomeSpeedTestSettings(settings) }
    }

    override fun setGroupManualSpeedTestSettings(settings: SpeedTestSettings) {
        scope.launch { preferences.setGroupManualSpeedTestSettings(settings) }
    }

    override fun cancelTests(cancelAuxiliaryTests: () -> Unit) {
        nodeTestCoordinator.cancelActiveTest()
        cancelAuxiliaryTests()
        latencyTester.cancelActiveTests()
        bandwidthTester.cancelActiveTests()
        Socks5HttpProbe.cancelActiveRequests()
        scope.launch(Dispatchers.IO) {
            io.github.all2next.vpn.modules.node.testing.latency.UrlTestManager.stop()
        }
    }

    private suspend fun testNodeDownloadBandwidthMbps(
        node: Node,
        durationMs: Long = speedTestDurationMs.value,
        downloadUrl: String = speedTestDownloadUrl.value
    ): Float =
        bandwidthTester.test(
            node,
            downloadUrl,
            durationMs,
            hysteriaUpMbps.value,
            hysteriaDownMbps.value,
            protocolCoreSettings.value.selectionModeFor(node.type)
        )
}
