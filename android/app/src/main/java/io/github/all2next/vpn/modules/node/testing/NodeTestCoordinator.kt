package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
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

/** 协调首页、当前节点和分组手动测速流程，并维护测速界面状态。 */
internal class NodeTestCoordinator(
    private val applicationContext: android.content.Context,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val selection: NodeSelectionPreferences,
    private val resultsStore: NodeTestResultsStore,
    private val repository: NodeRepository,
    private val currentNodeListSnapshot: suspend () -> List<Node>,
    private val activeConnectionNode: kotlinx.coroutines.flow.StateFlow<Node?>,
    private val speedTestSettings: kotlinx.coroutines.flow.StateFlow<SpeedTestSettings>,
    private val preferredConnectionSettings: kotlinx.coroutines.flow.StateFlow<PreferredConnectionSettings>,
    private val hysteriaUpMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val hysteriaDownMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val cancelRequests: () -> Unit,
    private val bandwidthTest: suspend (Node, Long, String) -> Float,
    private val executor: NodeTestExecutor,
    private val onNodeTestingChanged: (String, Boolean) -> Unit,
    private val _isTesting: kotlinx.coroutines.flow.MutableStateFlow<Boolean>,
    private val _speedTestProgress: kotlinx.coroutines.flow.MutableStateFlow<SpeedTestProgress?>,
    private val _unlockTestState: kotlinx.coroutines.flow.MutableStateFlow<UnlockTestUiState>,
    private val _lastTestResultSortMode: kotlinx.coroutines.flow.MutableStateFlow<NodeTestResultSortMode>,
) {
    private val candidateTestRunner = HomeCandidateTestRunner(
        applicationContext = applicationContext,
        resultsStore = resultsStore,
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
            resultsStore.updateDownloadMbps(node.id, speedMbps, false)
            return speedMbps
        } finally {
            onNodeTestingChanged(node.id, false)
        }
    }

    private suspend fun testEntry(
        nodes: List<Node>, settings: SpeedTestSettings, title: String, manual: Boolean = false
    ) {
        val total = nodes.size
        updateSpeedTestProgress(title, SpeedTestStage.TCPING.title, 0, total, manual)
        executor.testTcping(nodes, settings.tcpingConcurrency, settings.tcpingTimeoutMs) { done, _ ->
            updateSpeedTestProgress(title, SpeedTestStage.TCPING.title, done, total, manual)
        }
        if (manual) _lastTestResultSortMode.value = NodeTestResultSortMode.TCPING_LATENCY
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

    /** 对当前节点执行面板展示的测试项，并读取共用测试参数；只保存结果，不筛选或连接节点。 */
    fun startCurrentNodeDataTest(displayStages: List<SpeedTestStage>) {
        scope.launch {
            if (GlobalTestExecution.isFetching()) {
                return@launch
            }

            val settings = speedTestSettings.value
            val stagesToRun = SpeedTestStage.entries.filter { it in displayStages }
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
                        SpeedTestStage.TCPING -> SpeedTestStage.TCPING.title
                        SpeedTestStage.URL_TEST -> "204 链路测试"
                        SpeedTestStage.BANDWIDTH -> "带宽测速"
                        SpeedTestStage.IP_QUALITY -> SpeedTestStage.IP_QUALITY.title
                    }
                    updateSpeedTestProgress(progressTitle, progressStage, total = 1)

                    when (stage) {
                        SpeedTestStage.TCPING ->
                            testEntry(listOf(node), settings, progressTitle)

                        SpeedTestStage.URL_TEST -> {
                            executor.runUrlTestNodes(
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

                        SpeedTestStage.IP_QUALITY -> {
                            candidateTestRunner.runUnlockTests(
                                settings = settings,
                                nodes = listOf(node),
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

    fun startHomeSpeedTest(onUnavailable: (String) -> Unit, onConnectBest: suspend (Node) -> Boolean) {
        scope.launch {
            if (GlobalTestExecution.isFetching()) {
                onUnavailable("正在更新线路，请稍后重试")
                return@launch
            }
            val settings = speedTestSettings.value
            val preferredSettings = preferredConnectionSettings.value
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
                val candidates = allNodes
                val connecting = java.util.concurrent.atomic.AtomicBoolean()
                val completedBandwidth = java.util.concurrent.atomic.AtomicInteger()
                var attempts = 0
                val tcpingLatencies = executor.testTcping(
                    candidates,
                    settings.tcpingConcurrency,
                    settings.tcpingTimeoutMs
                ) { done, total ->
                    if (!connecting.get()) {
                        updateSpeedTestProgress(progressTitle, "TCPing 测试", done, total)
                    }
                }.associate { it.nodeId to it.latency }
                val afterTcping = SpeedTestCandidateSelector.afterTcping(
                    candidates.map { node ->
                        SpeedTestCandidateSelector.Candidate(
                            node.id,
                            tcpingLatencies[node.id] ?: -1,
                            SpeedTestCandidateSelector.tcpingOptional(node.type)
                        )
                    }
                )
                if (afterTcping.isEmpty()) {
                    currentCoroutineContext().ensureActive()
                    noMatch()
                    return@launch
                }
                val urlTestNodes = afterTcping.mapNotNull { candidate -> nodesById[candidate.id] }
                val connected = executor.withUrlBatch(urlTestNodes) {
                    val urlTestResults = executor.sampleBatch(
                        urlTestNodes, settings.urlTestConcurrency, settings.urlTestWarmupTimeoutMs,
                        settings.urlTestMeasurementTimeoutMs, settings.urlTestUrl, settings.urlTestBackupUrl,
                        onProgress = { done, total ->
                            if (!connecting.get()) {
                                updateSpeedTestProgress(progressTitle, "204 链路测试", done, total)
                            }
                        }
                    )
                    val samples = urlTestResults.map { result ->
                        SpeedTestCandidateSelector.Sample(result.nodeId, result.latency)
                    }
                    val bandwidthTotal = SpeedTestCandidateSelector.afterUrlTest(samples).size
                    SpeedTestCandidateSelector.select(
                        preferredSettings,
                        samples,
                        bandwidth = { id ->
                            if (!connecting.get()) {
                                updateSpeedTestProgress(
                                    progressTitle, "带宽测速", completedBandwidth.get(), bandwidthTotal
                                )
                            }
                            testNodeDownloadBandwidthMbps(
                                nodesById.getValue(id), settings.bandwidthTestDurationMs, settings.bandwidthTestUrl
                            ).also {
                                completedBandwidth.incrementAndGet()
                                if (!connecting.get()) {
                                    updateSpeedTestProgress(
                                        progressTitle, "带宽测速", completedBandwidth.get(), bandwidthTotal
                                    )
                                }
                            }
                        },
                        connect = { id ->
                            currentCoroutineContext().ensureActive()
                            connecting.set(true)
                            updateSpeedTestProgress(progressTitle, "正在连接 · 第 ${++attempts} 条")
                            onConnectBest(nodesById.getValue(id)).also { success ->
                                if (success) cancelRequests() else connecting.set(false)
                            }
                        }
                    )
                }
                if (!connected) noMatch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                onUnavailable("线路优选失败，请重试")
                Log.e("NodeTestCoordinator", "Automatic selection failed", e)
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
            val settings = speedTestSettings.value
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
                ManualGroupTestStage.TCPING -> SpeedTestStage.TCPING.title
                ManualGroupTestStage.URL_TEST -> "204 链路测试"
                ManualGroupTestStage.BANDWIDTH -> "带宽测速"
                ManualGroupTestStage.IP_QUALITY -> SpeedTestStage.IP_QUALITY.title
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
                    ManualGroupTestStage.TCPING ->
                        testEntry(currentGroupNodes, settings, progressTitle, manual = true)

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
                            concurrency = settings.urlTestConcurrency,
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
                        _lastTestResultSortMode.value = NodeTestResultSortMode.URL_TEST_LATENCY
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
                        candidates
                            .chunked(
                                settings.bandwidthTestConcurrency
                            )
                            .forEach { batch ->
                                coroutineScope {
                                    batch.map { node ->
                                        async {
                                            testNodeDownloadBandwidthMbps(
                                                node = node,
                                                durationMs = settings.bandwidthTestDurationMs,
                                                downloadUrl = settings.bandwidthTestUrl
                                            )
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
                            }
                        _lastTestResultSortMode.value =
                            NodeTestResultSortMode.DOWNLOAD_BANDWIDTH
                    }

                    ManualGroupTestStage.IP_QUALITY -> {
                        candidateTestRunner.runUnlockTests(
                            settings = settings,
                            nodes = currentGroupNodes,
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

    fun cancelActiveTest() {
        activeTestJob?.takeIf { it.isActive }?.cancel(
            CancellationException("Tests forcibly interrupted by user")
        )
    }
}
