package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.enabledQualityStages
import io.github.all2next.vpn.shared.model.normalizeSpeedTestStageOrder
import io.github.all2next.vpn.modules.node.api.SpeedTestProgress
import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import io.github.all2next.vpn.shared.tasks.GlobalTestExecution
import android.util.Log
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job

import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode
import io.github.all2next.vpn.modules.node.grouping.domain.SpeedTestCandidateSelector
import io.github.all2next.vpn.modules.node.api.LinkTypeTestResult

/** 协调首页、当前节点和分组手动测速流程，并维护测速界面状态。 */
internal class NodeTestCoordinator(
    private val applicationContext: android.content.Context,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val selection: NodeSelectionPreferences,
    private val resultsStore: NodeTestResultsStore,
    private val repository: NodeRepository,
    private val currentNodeListSnapshot: suspend () -> List<Node>,
    private val activeConnectionNode: kotlinx.coroutines.flow.StateFlow<Node?>,
    private val homeSpeedTestSettings: kotlinx.coroutines.flow.StateFlow<SpeedTestSettings>,
    private val groupManualSpeedTestSettings: kotlinx.coroutines.flow.StateFlow<SpeedTestSettings>,
    private val protocolCoreSettings: kotlinx.coroutines.flow.StateFlow<ProtocolCoreSettings>,
    private val hysteriaUpMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val hysteriaDownMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    activePhysicalNetwork: () -> android.net.Network?,
    private val bandwidthTest: suspend (Node, Long, String) -> Float,
    private val executor: NodeTestExecutor,
    private val onNodeTestingChanged: (String, Boolean) -> Unit,
    private val _isTesting: kotlinx.coroutines.flow.MutableStateFlow<Boolean>,
    private val _speedTestProgress: kotlinx.coroutines.flow.MutableStateFlow<SpeedTestProgress?>,
    private val _unlockTestState: kotlinx.coroutines.flow.MutableStateFlow<UnlockTestUiState>,
    private val _linkTypeTestResult: kotlinx.coroutines.flow.MutableStateFlow<LinkTypeTestResult>,
    private val _lastTestResultSortMode: kotlinx.coroutines.flow.MutableStateFlow<NodeTestResultSortMode>,
) {
    private val candidateTestRunner = HomeCandidateTestRunner(
        applicationContext = applicationContext,
        resultsStore = resultsStore,
        activePhysicalNetwork = activePhysicalNetwork,
        protocolCoreSettings = protocolCoreSettings,
        hysteriaUpMbps = hysteriaUpMbps,
        hysteriaDownMbps = hysteriaDownMbps,
        onNodeTestingChanged = onNodeTestingChanged,
        updateProgress = ::updateSpeedTestProgress
    )
    private val _isAutoSelecting = MutableStateFlow(false)
    val isAutoSelecting = _isAutoSelecting.asStateFlow()
    private var activeTestJob: kotlinx.coroutines.Job? = null

    private suspend fun testNodeDownloadBandwidthMbps(
        node: Node,
        durationMs: Long,
        downloadUrl: String
    ): Float {
        onNodeTestingChanged(node.id, true)
        try {
            val speedMbps = bandwidthTest(node, durationMs, downloadUrl)
            resultsStore.updateDownloadMbps(node.id, speedMbps)
            return speedMbps
        } finally {
            onNodeTestingChanged(node.id, false)
        }
    }

    private fun updateSpeedTestProgress(
        title: String,
        stage: String,
        completed: Int = 0,
        total: Int = 0,
        isManualGroupTest: Boolean = false
    ) {
        _speedTestProgress.value = SpeedTestProgress(
            title = title,
            stage = stage,
            completed = completed.coerceAtLeast(0),
            total = total.coerceAtLeast(0),
            isManualGroupTest = isManualGroupTest
        )
    }

    /** 对当前节点执行面板展示的测试项，并读取手动测试参数；只保存结果，不筛选或连接节点。 */
    fun startCurrentNodeDataTest(displayStages: List<SpeedTestStage>) {
        scope.launch {
            if (GlobalTestExecution.isFetching()) {
                return@launch
            }

            val settings = groupManualSpeedTestSettings.value
            val stagesToRun = normalizeSpeedTestStageOrder(settings.stageOrder)
                .filter { it in displayStages }
            if (stagesToRun.isEmpty()) {
                return@launch
            }
            if (SpeedTestStage.IP_QUALITY in stagesToRun && settings.unlockTestIds.isEmpty()) {
                return@launch
            }
            if (!GlobalTestExecution.tryStart("当前节点数据测试")) {
                return@launch
            }

            val testJob = currentCoroutineContext()[Job]
            activeTestJob = testJob
            _isTesting.value = true
            val progressTitle = "当前节点数据测试"
            updateSpeedTestProgress(progressTitle, "准备测试")
            try {
                val nodeId = activeConnectionNode.value?.id
                    ?: selection.selectedNodeId.first()
                val node = nodeId?.let { repository.findById(it) }
                if (node == null) {
                    return@launch
                }

                for (stage in stagesToRun) {
                    currentCoroutineContext().ensureActive()
                    val progressStage = when (stage) {
                        SpeedTestStage.TCPING -> "TCPing"
                        SpeedTestStage.URL_TEST -> "URL Test"
                        SpeedTestStage.BANDWIDTH -> "带宽测速"
                        SpeedTestStage.LINK_TYPE -> "第 4 项链路类型检测"
                        SpeedTestStage.IP_QUALITY -> "第 5 项流媒体与 AI 解锁检测"
                    }
                    updateSpeedTestProgress(progressTitle, progressStage, total = 1)

                    when (stage) {
                        SpeedTestStage.TCPING -> {
                            executor.internalTestNodes(
                                currentNodes = listOf(node),
                                concurrency = 1,
                                timeoutMs = settings.tcpingTimeoutMs,
                                autoDeleteTimeoutNodes = false,
                                rememberLastTestResultMode = false,
                                onProgress = { completed, total ->
                                    updateSpeedTestProgress(
                                        progressTitle,
                                        progressStage,
                                        completed,
                                        total
                                    )
                                }
                            )
                        }

                        SpeedTestStage.URL_TEST -> {
                            val results = executor.runUrlTestNodes(
                                nodes = listOf(node),
                                concurrency = 1,
                                warmupTimeoutMs = settings.urlTestWarmupTimeoutMs,
                                measurementTimeoutMs = settings.urlTestMeasurementTimeoutMs,
                                targetUrl = settings.urlTestUrl,
                                fallbackUrl = settings.urlTestBackupUrl,
                                onProgress = { completed, total ->
                                    updateSpeedTestProgress(
                                        progressTitle,
                                        progressStage,
                                        completed,
                                        total
                                    )
                                }
                            )
                            executor.finishUrlTestResults(
                                results,
                                autoDeleteTimeoutNodes = false,
                                rememberLastTestResultMode = false
                            )
                        }

                        SpeedTestStage.BANDWIDTH -> {
                            testNodeDownloadBandwidthMbps(
                                node = node,
                                durationMs = settings.bandwidthTestDurationMs,
                                downloadUrl = settings.bandwidthTestUrl
                            )
                            updateSpeedTestProgress(
                                progressTitle,
                                progressStage,
                                completed = 1,
                                total = 1
                            )
                        }

                        SpeedTestStage.LINK_TYPE -> {
                            candidateTestRunner.runHomeCandidateFilterTests(
                                settings = settings.copy(
                                    linkTypeAcceptDirect = true,
                                    linkTypeAcceptRelay = true,
                                    linkTypeAcceptCdnRelay = true
                                ),
                                nodes = listOf(node),
                                runLinkType = true,
                                runUnlockTests = false,
                                title = progressTitle,
                                progressStage = progressStage
                            )
                            val storedResults = resultsStore.read(node.id)
                            _linkTypeTestResult.value = storedResults?.linkType
                                ?: LinkTypeTestResult()
                        }

                        SpeedTestStage.IP_QUALITY -> {
                            candidateTestRunner.runHomeCandidateFilterTests(
                                settings = settings,
                                nodes = listOf(node),
                                runLinkType = false,
                                runUnlockTests = true,
                                title = progressTitle,
                                progressStage = progressStage
                            )
                            val storedResults = resultsStore.read(node.id)
                            _unlockTestState.value = storedResults?.unlockTests
                                ?: UnlockTestUiState()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("NodeTestCoordinator", "Current node data test failed", error)
            } finally {
                if (activeTestJob === testJob) activeTestJob = null
                _isTesting.value = false
                _speedTestProgress.value = null
                GlobalTestExecution.finish()
            }
        }
    }

    /** 按自动优选线路设置筛选节点并连接测速结果最好的节点。 */
    fun startHomeSpeedTest(onUnavailable: (String) -> Unit, onConnectBest: (Node) -> Unit) {
        scope.launch {
            if (GlobalTestExecution.isFetching()) {
                onUnavailable("正在更新线路，请稍后重试")
                return@launch
            }
            val settings = homeSpeedTestSettings.value
            val shouldRunUnlockTests =
                settings.unlockTestsEnabled && settings.unlockTestIds.isNotEmpty()
            val hasSelectionTests = settings.enabledQualityStages.isNotEmpty()
            if (!hasSelectionTests && !settings.linkTypeTestEnabled && !shouldRunUnlockTests
            ) {
                onUnavailable("请先启用优选检测项，或关闭自动优选线路")
                return@launch
            }
            if (!GlobalTestExecution.tryStart("自动优选线路")) {
                onUnavailable("已有检测正在进行，请稍后重试")
                return@launch
            }

            val testJob = currentCoroutineContext()[Job]
            activeTestJob = testJob
            _isAutoSelecting.value = true
            _isTesting.value = true
            suspend fun noMatch() {
                currentCoroutineContext().ensureActive()
                onUnavailable("当前分组没有符合优选条件的线路")
            }
            val progressTitle = "自动优选线路"
            updateSpeedTestProgress(progressTitle, "准备测试")
            try {
                val allNodes = currentNodeListSnapshot()
                if (allNodes.isEmpty()) {
                    currentCoroutineContext().ensureActive()
                    onUnavailable("当前分组没有可供优选的线路")
                    return@launch
                }

                val nodesById = allNodes.associateBy { it.id }
                val stageResults = mutableMapOf<SpeedTestStage, List<Node>>()

                fun stageCandidates(stage: SpeedTestStage) = SpeedTestCandidateSelector.candidatesForStage(
                    settings = settings, stage = stage, currentGroupCandidates = allNodes,
                    previousResults = stageResults
                )

                // 阶段顺序固定为 1 -> 2 -> 3；关闭任一阶段时跳过，但不改变后续顺序。
                if (settings.tcpingEnabled) {
                    val tcpingNodes = stageCandidates(SpeedTestStage.TCPING)
                    updateSpeedTestProgress(
                        title = progressTitle,
                        stage = "TCPing",
                        total = tcpingNodes.size
                    )
                    val tcpingResults = executor.internalTestNodes(
                        currentNodes = tcpingNodes,
                        concurrency = SpeedTestCandidateSelector.concurrencyForStage(
                            settings,
                            SpeedTestStage.TCPING,
                            tcpingNodes.size
                        ),
                        timeoutMs = settings.tcpingTimeoutMs,
                        protectSelection = true,
                        autoDeleteTimeoutNodes = settings.tcpingAutoDeleteTimeoutNodes,
                        onProgress = { completed, total ->
                            updateSpeedTestProgress(
                                title = progressTitle,
                                stage = "TCPing",
                                completed = completed,
                                total = total
                            )
                        }
                    )
                    val candidates = tcpingResults
                        .filter { it.isAvailable && it.latency > 0 }
                        .sortedBy { it.latency }
                        .mapNotNull { nodesById[it.nodeId] }
                    val retainedResults = SpeedTestCandidateSelector.retainResultsForStage(
                        settings, SpeedTestStage.TCPING, candidates
                    )
                    stageResults[SpeedTestStage.TCPING] = retainedResults
                    if (retainedResults.isEmpty()) {
                        return@launch noMatch()
                    }
                }

                if (settings.urlTestEnabled) {
                    val urlTestNodes = stageCandidates(SpeedTestStage.URL_TEST)
                    updateSpeedTestProgress(
                        title = progressTitle,
                        stage = "URL Test",
                        total = urlTestNodes.size
                    )
                    val urlTestResults = executor.runUrlTestNodes(
                        nodes = urlTestNodes,
                        concurrency = SpeedTestCandidateSelector.concurrencyForStage(
                            settings,
                            SpeedTestStage.URL_TEST,
                            urlTestNodes.size
                        ),
                        warmupTimeoutMs = settings.urlTestWarmupTimeoutMs,
                        measurementTimeoutMs = settings.urlTestMeasurementTimeoutMs,
                        targetUrl = settings.urlTestUrl,
                        fallbackUrl = settings.urlTestBackupUrl,
                        onProgress = { completed, total ->
                            updateSpeedTestProgress(
                                title = progressTitle,
                                stage = "URL Test",
                                completed = completed,
                                total = total
                            )
                        }
                    )
                    executor.finishUrlTestResults(
                        urlTestResults,
                        protectSelection = true,
                        autoDeleteTimeoutNodes = settings.urlTestAutoDeleteTimeoutNodes
                    )
                    val candidates = urlTestResults
                        .filter { it.isAvailable && it.latency > 0 }
                        .sortedBy { it.latency }
                        .mapNotNull { nodesById[it.nodeId] }
                    val retainedResults = SpeedTestCandidateSelector.retainResultsForStage(
                        settings, SpeedTestStage.URL_TEST, candidates
                    )
                    stageResults[SpeedTestStage.URL_TEST] = retainedResults
                    if (retainedResults.isEmpty()) {
                        return@launch noMatch()
                    }
                }

                var eligibleNodes = if (settings.bandwidthEnabled) {
                    val speedTestNodes = stageCandidates(SpeedTestStage.BANDWIDTH)
                    updateSpeedTestProgress(
                        title = progressTitle,
                        stage = "带宽测速",
                        total = speedTestNodes.size
                    )
                    var completedBandwidthNodes = 0
                    val speedResults = speedTestNodes
                        .chunked(
                            SpeedTestCandidateSelector.concurrencyForStage(
                                settings,
                                SpeedTestStage.BANDWIDTH,
                                speedTestNodes.size
                            )
                        )
                        .flatMap { batch ->
                            val results = coroutineScope {
                                batch.map { node ->
                                    async {
                                        val speedMbps = testNodeDownloadBandwidthMbps(
                                            node = node,
                                            durationMs = settings.bandwidthTestDurationMs,
                                            downloadUrl = settings.bandwidthTestUrl
                                        )
                                        node to speedMbps
                                    }
                                }.awaitAll()
                            }
                            completedBandwidthNodes += batch.size
                            updateSpeedTestProgress(
                                title = progressTitle,
                                stage = "带宽测速",
                                completed = completedBandwidthNodes,
                                total = speedTestNodes.size
                            )
                            results
                        }
                    _lastTestResultSortMode.value =
                        NodeTestResultSortMode.DOWNLOAD_BANDWIDTH
                    val deleteLowBandwidth = settings.bandwidthAutoDeleteLowSpeedNodes
                    val bandwidthThreshold = settings.bandwidthAutoDeleteThresholdMbps
                    if (deleteLowBandwidth) {
                        executor.deleteNodes(
                            protectSelection = true,
                            nodeIds = speedResults
                                .filter { (_, speedMbps) -> speedMbps < bandwidthThreshold.toFloat() }
                                .map { (node, _) -> node.id }
                        )
                    }
                    val orderedSpeedResults = speedResults
                        .filter { (_, speedMbps) ->
                            !deleteLowBandwidth || speedMbps >= bandwidthThreshold.toFloat()
                        }
                        .sortedWith(
                            compareByDescending<Pair<Node, Float>> { it.second }
                                .thenBy { it.first.latency }
                        )
                    val retainedNodes = SpeedTestCandidateSelector.retainResultsForStage(
                        settings,
                        SpeedTestStage.BANDWIDTH,
                        orderedSpeedResults
                    ).map { it.first }
                    stageResults[SpeedTestStage.BANDWIDTH] = retainedNodes
                    retainedNodes
                } else {
                    settings.enabledQualityStages.lastOrNull()
                        ?.let { stageResults[it] }
                        ?: allNodes
                }

                if (settings.linkTypeTestEnabled || shouldRunUnlockTests) {
                    val firstFilterStage = if (settings.linkTypeTestEnabled) {
                        SpeedTestStage.LINK_TYPE
                    } else {
                        SpeedTestStage.IP_QUALITY
                    }
                    val candidates = stageCandidates(firstFilterStage)
                    updateSpeedTestProgress(
                        title = progressTitle,
                        stage = "第 4、5 项筛选线路",
                        total = candidates.size
                    )
                    val filterResults = candidateTestRunner.runHomeCandidateFilterTests(
                        settings = settings,
                        nodes = candidates,
                        runLinkType = settings.linkTypeTestEnabled,
                        runUnlockTests = shouldRunUnlockTests,
                        title = progressTitle
                    )
                    if (settings.linkTypeTestEnabled) {
                        val linkTypeCandidates = filterResults
                            .filter(HomeCandidateFilterResult::linkTypePassed)
                            .map(HomeCandidateFilterResult::node)
                        stageResults[SpeedTestStage.LINK_TYPE] = linkTypeCandidates
                        if (linkTypeCandidates.isEmpty()) {
                            return@launch noMatch()
                        }
                    }
                    if (shouldRunUnlockTests) {
                        val unlockCandidates = filterResults
                            .filter(HomeCandidateFilterResult::unlockTestsPassed)
                            .map(HomeCandidateFilterResult::node)
                        stageResults[SpeedTestStage.IP_QUALITY] = unlockCandidates
                        if (unlockCandidates.isEmpty()) {
                            return@launch noMatch()
                        }
                    }
                    eligibleNodes = when {
                        shouldRunUnlockTests -> stageResults[SpeedTestStage.IP_QUALITY].orEmpty()
                        settings.linkTypeTestEnabled -> stageResults[SpeedTestStage.LINK_TYPE].orEmpty()
                        else -> eligibleNodes
                    }
                }

                val bestNode = eligibleNodes.firstOrNull()
                if (bestNode == null) {
                    return@launch noMatch()
                }

                val storedResults = resultsStore.read(bestNode.id)
                if (settings.linkTypeTestEnabled) {
                    _linkTypeTestResult.value = storedResults?.linkType
                        ?: LinkTypeTestResult()
                }
                if (shouldRunUnlockTests) {
                    _unlockTestState.value = storedResults?.unlockTests
                        ?: UnlockTestUiState()
                }
                Log.i(
                    "NodeTestCoordinator",
                    "Speed test filters retained ${eligibleNodes.size} routes; " +
                        "requesting a connection for the best route"
                )
                currentCoroutineContext().ensureActive()
                onConnectBest(bestNode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                onUnavailable("线路优选失败，请重试")
                Log.e("NodeTestCoordinator", "Speed test settings failed", e)
            } finally {
                if (activeTestJob === testJob) activeTestJob = null
                _isAutoSelecting.value = false
                _isTesting.value = false
                _speedTestProgress.value = null
                GlobalTestExecution.finish()
            }
        }
    }

    /** 清除当前节点列表分组内的全部测试结果。 */
    fun clearNodeTestResults(
        groupNodes: List<Node>,
        onComplete: (String, Boolean) -> Unit
    ) {
        scope.launch {
            try {
                val clearedCount = resultsStore.clear(groupNodes.map(Node::id))
                onComplete("已清理 $clearedCount 个节点的测试数据", true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e("NodeTestCoordinator", "Failed to clear node test results", e)
                onComplete("清理测试数据失败：${e.message ?: "未知错误"}", false)
            }
        }
    }

    /** 按手动测速设置执行当前线路详情页中的单阶段测试。 */
    fun runManualGroupTest(groupNodes: List<Node>, stage: ManualGroupTestStage) {
        scope.launch {
            if (GlobalTestExecution.isFetching()) {
                return@launch
            }
            val settings = groupManualSpeedTestSettings.value
            if (stage == ManualGroupTestStage.IP_QUALITY && settings.unlockTestIds.isEmpty()) {
                return@launch
            }
            if (!GlobalTestExecution.tryStart("分组内手动测试：$stage")) {
                return@launch
            }

            val testJob = currentCoroutineContext()[Job]
            activeTestJob = testJob
            _isTesting.value = true
            val progressTitle = "分组手动测试"
            val progressStage = when (stage) {
                ManualGroupTestStage.TCPING -> "TCPing"
                ManualGroupTestStage.URL_TEST -> "URL Test"
                ManualGroupTestStage.BANDWIDTH -> "带宽测速"
                ManualGroupTestStage.LINK_TYPE -> "第 4 项链路类型检测"
                ManualGroupTestStage.IP_QUALITY -> "第 5 项流媒体与 AI 解锁检测"
            }
            updateSpeedTestProgress(
                title = progressTitle,
                stage = progressStage,
                isManualGroupTest = true
            )
            try {
                val latestNodesById = repository.all.first().associateBy(Node::id)
                val currentGroupNodes = groupNodes.mapNotNull { latestNodesById[it.id] }
                if (currentGroupNodes.isEmpty()) {
                    return@launch
                }

                when (stage) {
                    ManualGroupTestStage.TCPING -> {
                        val candidates = currentGroupNodes
                        updateSpeedTestProgress(
                            title = progressTitle,
                            stage = progressStage,
                            total = candidates.size,
                            isManualGroupTest = true
                        )
                        executor.internalTestNodes(
                            currentNodes = candidates,
                            concurrency = SpeedTestCandidateSelector.concurrencyForStage(
                                settings,
                                SpeedTestStage.TCPING,
                                candidates.size
                            ),
                            timeoutMs = settings.tcpingTimeoutMs,
                            autoDeleteTimeoutNodes = settings.tcpingAutoDeleteTimeoutNodes,
                            onProgress = { completed, total ->
                                updateSpeedTestProgress(
                                    title = progressTitle,
                                    stage = progressStage,
                                    completed = completed,
                                    total = total,
                                    isManualGroupTest = true
                                )
                            }
                        )
                    }

                    ManualGroupTestStage.URL_TEST -> {
                        val candidates = currentGroupNodes
                        updateSpeedTestProgress(
                            title = progressTitle,
                            stage = progressStage,
                            total = candidates.size,
                            isManualGroupTest = true
                        )
                        val results = executor.runUrlTestNodes(
                            nodes = candidates,
                            concurrency = SpeedTestCandidateSelector.concurrencyForStage(
                                settings,
                                SpeedTestStage.URL_TEST,
                                candidates.size
                            ),
                            warmupTimeoutMs = settings.urlTestWarmupTimeoutMs,
                            measurementTimeoutMs = settings.urlTestMeasurementTimeoutMs,
                            targetUrl = settings.urlTestUrl,
                            fallbackUrl = settings.urlTestBackupUrl,
                            onProgress = { completed, total ->
                                updateSpeedTestProgress(
                                    title = progressTitle,
                                    stage = progressStage,
                                    completed = completed,
                                    total = total,
                                    isManualGroupTest = true
                                )
                            }
                        )
                        if (results.isEmpty()) {
                            return@launch
                        }
                        executor.finishUrlTestResults(
                            results,
                            autoDeleteTimeoutNodes = settings.urlTestAutoDeleteTimeoutNodes
                        )
                    }

                    ManualGroupTestStage.BANDWIDTH -> {
                        val candidates = currentGroupNodes
                        updateSpeedTestProgress(
                            title = progressTitle,
                            stage = progressStage,
                            total = candidates.size,
                            isManualGroupTest = true
                        )
                        var completedBandwidthNodes = 0
                        val speedResults = candidates
                            .chunked(
                                SpeedTestCandidateSelector.concurrencyForStage(
                                    settings,
                                    SpeedTestStage.BANDWIDTH,
                                    candidates.size
                                )
                            )
                            .flatMap { batch ->
                                val results = coroutineScope {
                                    batch.map { node ->
                                        async {
                                            val speedMbps = testNodeDownloadBandwidthMbps(
                                                node = node,
                                                durationMs = settings.bandwidthTestDurationMs,
                                                downloadUrl = settings.bandwidthTestUrl
                                            )
                                            node to speedMbps
                                        }
                                    }.awaitAll()
                                }
                                completedBandwidthNodes += batch.size
                                updateSpeedTestProgress(
                                    title = progressTitle,
                                    stage = progressStage,
                                    completed = completedBandwidthNodes,
                                    total = candidates.size,
                                    isManualGroupTest = true
                                )
                                results
                            }
                        if (settings.bandwidthAutoDeleteLowSpeedNodes) {
                            val threshold = settings.bandwidthAutoDeleteThresholdMbps
                            executor.deleteNodes(
                                nodeIds = speedResults
                                    .filter { (_, speedMbps) -> speedMbps < threshold.toFloat() }
                                    .map { (node, _) -> node.id }
                            )
                        }
                        _lastTestResultSortMode.value =
                            NodeTestResultSortMode.DOWNLOAD_BANDWIDTH
                    }

                    ManualGroupTestStage.LINK_TYPE -> {
                        candidateTestRunner.runHomeCandidateFilterTests(
                            settings = settings.copy(
                                linkTypeAcceptDirect = true,
                                linkTypeAcceptRelay = true,
                                linkTypeAcceptCdnRelay = true
                            ),
                            nodes = currentGroupNodes,
                            runLinkType = true,
                            runUnlockTests = false,
                            title = progressTitle,
                            progressStage = progressStage,
                            isManualGroupTest = true
                        )
                    }

                    ManualGroupTestStage.IP_QUALITY -> {
                        candidateTestRunner.runHomeCandidateFilterTests(
                            settings = settings,
                            nodes = currentGroupNodes,
                            runLinkType = false,
                            runUnlockTests = true,
                            title = progressTitle,
                            progressStage = progressStage,
                            isManualGroupTest = true
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("NodeTestCoordinator", "Manual group test failed: $stage", error)
            } finally {
                if (activeTestJob === testJob) activeTestJob = null
                _isTesting.value = false
                _speedTestProgress.value = null
                GlobalTestExecution.finish()
            }
        }
    }

    /** 在不创建 TUN/VPN 的情况下，用临时代理会话批量筛选候选线路。 */


    fun cancelActiveTest() {
        activeTestJob?.takeIf { it.isActive }?.cancel(
            CancellationException("Tests forcibly interrupted by user")
        )
    }
}
