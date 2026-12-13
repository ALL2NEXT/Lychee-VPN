package io.github.all2next.vpn.modules.node.testing

import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.modules.node.api.UnlockTestUiState
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

import io.github.all2next.vpn.modules.node.grouping.domain.SpeedTestCandidateSelector
import io.github.all2next.vpn.modules.node.testing.common.NodeTestProxyManager
import io.github.all2next.vpn.shared.model.UnlockTestCatalog
import io.github.all2next.vpn.modules.node.testing.unlock.UnlockTestClassifier
import io.github.all2next.vpn.shared.model.UnlockTestDefinition
import io.github.all2next.vpn.modules.node.api.UnlockTestResult
import io.github.all2next.vpn.modules.node.testing.unlock.UnlockTestRunner
import io.github.all2next.vpn.modules.node.api.UnlockTestState
/** 通过临时代理检测候选线路的服务解锁能力。 */
internal class HomeCandidateTestRunner(
    private val applicationContext: android.content.Context,
    private val resultsStore: NodeTestResultsStore,
    private val protocolCoreSettings: kotlinx.coroutines.flow.StateFlow<ProtocolCoreSettings>,
    private val hysteriaUpMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val hysteriaDownMbps: kotlinx.coroutines.flow.StateFlow<Int>,
    private val onNodeTestingChanged: (String, Boolean) -> Unit,
    private val updateProgress: (String, String, Int, Int, Boolean) -> Unit
) {
    private fun updateSpeedTestProgress(
        title: String,
        stage: String,
        completed: Int = 0,
        total: Int = 0,
        isManualGroupTest: Boolean = false
    ) {
        updateProgress(
            title,
            stage,
            completed.coerceAtLeast(0),
            total.coerceAtLeast(0),
            isManualGroupTest
        )
    }

    internal suspend fun runUnlockTests(
        settings: SpeedTestSettings,
        nodes: List<Node>,
        title: String,
        progressStage: String = SpeedTestStage.IP_QUALITY.title,
        isManualGroupTest: Boolean = false
    ): List<Node> = coroutineScope {
        if (nodes.isEmpty()) return@coroutineScope emptyList()

        val definitions = UnlockTestCatalog.definitions.filter { it.id in settings.unlockTestIds }
        if (definitions.isEmpty()) return@coroutineScope emptyList()
        val nodeSemaphore = Semaphore(
            SpeedTestCandidateSelector.concurrencyForStage(settings, SpeedTestStage.IP_QUALITY, nodes.size)
        )
        val unlockRequestSemaphore = Semaphore(
            settings.unlockTestRequestConcurrency.coerceIn(
                1,
                SpeedTestSettings.MAX_PRE_VPN_TEST_CONCURRENCY
            )
        )
        val progressMutex = Mutex()
        var completed = 0

        nodes.map { node ->
            async {
                val outcome = nodeSemaphore.withPermit {
                    onNodeTestingChanged(node.id, true)
                    var proxySession: NodeTestProxyManager.Session? = null
                    try {
                        val session = NodeTestProxyManager.createSession(
                            context = applicationContext,
                            node = node,
                            hysteriaUpMbps = hysteriaUpMbps.value,
                            hysteriaDownMbps = hysteriaDownMbps.value,
                            selectionMode = protocolCoreSettings.value.selectionModeFor(node.type)
                        )
                        proxySession = session
                        val started = withTimeoutOrNull(PRE_VPN_TEST_SESSION_START_TIMEOUT_MS) {
                            session.start()
                        } == true
                        if (!started) {
                            val message = "线路临时代理启动失败，无法检测解锁状态"
                        persistUnlockTestResult(node.id, unlockTestFailureState(definitions, message))
                        return@withPermit null
                        }

                    val unlockState = runUnlockTestsForCandidate(
                        node = node,
                        endpoint = session.endpoint,
                        definitions = definitions,
                        requestSemaphore = unlockRequestSemaphore
                    )
                    node.takeIf {
                        unlockState.items.size == definitions.size &&
                            unlockState.items.all { it.state == UnlockTestState.UNLOCKED }
                    }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.w("NodeTestCoordinator", "Pre-VPN candidate test failed for ${node.id}", error)
                    val message = "临时代理测试失败：${error.message ?: "未知错误"}"
                    persistUnlockTestResult(node.id, unlockTestFailureState(definitions, message))
                    null
                    } finally {
                        // 结果已持久化即可展示，代理清理不占用列表的测试中状态。
                        onNodeTestingChanged(node.id, false)
                        proxySession?.let { session ->
                            withContext(NonCancellable + Dispatchers.IO) {
                                runCatching { session.stop() }
                            }
                        }
                    }
                }
                progressMutex.withLock {
                    completed += 1
                    updateSpeedTestProgress(
                        title = title,
                        stage = progressStage,
                        completed = completed,
                        total = nodes.size,
                        isManualGroupTest = isManualGroupTest
                    )
                }
                outcome
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun runUnlockTestsForCandidate(
        node: Node,
        endpoint: LocalSocksEndpoint,
        definitions: List<UnlockTestDefinition>,
        requestSemaphore: Semaphore
    ): UnlockTestUiState {
        val results = UnlockTestRunner(endpoint).use { runner ->
            coroutineScope {
                definitions.map { definition ->
                    async {
                        requestSemaphore.withPermit {
                            try {
                                runner.run(definition)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Throwable) {
                                UnlockTestClassifier.error(definition, error)
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        val fullySupported = results.count { it.state == UnlockTestState.UNLOCKED }
        val state = UnlockTestUiState(
            items = results,
            isRunning = false,
            message = "检测完成：${fullySupported}/${results.size} 项完全支持"
        )
        persistUnlockTestResult(node.id, state)
        return state
    }

    private fun unlockTestFailureState(
        definitions: List<UnlockTestDefinition>,
        message: String
    ) = UnlockTestUiState(
        items = definitions.map { definition ->
            UnlockTestResult(
                definition = definition,
                state = UnlockTestState.ERROR,
                statusText = "检测失败",
                description = message
            )
        },
        message = message
    )

    private suspend fun persistUnlockTestResult(nodeId: String, state: UnlockTestUiState) {
        if (state.isRunning || state.items.isEmpty()) return
        runCatching {
            resultsStore.saveUnlockTests(nodeId, state)
        }.onFailure { error -> Log.w("NodeTestCoordinator", "Failed to persist IP test results", error) }
    }

    private companion object {
        const val PRE_VPN_TEST_SESSION_START_TIMEOUT_MS = 30_000L
    }
}
