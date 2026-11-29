package io.github.HanJason233.chimera.feature.connection.failover

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import io.github.HanJason233.chimera.core.engine.*
import io.github.HanJason233.chimera.core.engine.xray.XrayVpnConfig
import io.github.HanJason233.chimera.core.network.socks.LocalSocksEndpoint
import io.github.HanJason233.chimera.core.network.socks.Socks5HttpProbe
import io.github.HanJason233.chimera.feature.connection.session.ServiceManager
import io.github.HanJason233.chimera.feature.settings.data.FailoverPreferences
import io.github.HanJason233.chimera.shared.model.FailoverDetectionSettings
import io.github.HanJason233.chimera.shared.model.FailoverProbeStepSettings
import io.github.HanJason233.chimera.shared.model.FailoverRuntimeState
import io.github.HanJason233.chimera.shared.model.FailoverSettings
import io.github.HanJason233.chimera.shared.model.FailoverTransferStrategy
import io.github.HanJason233.chimera.shared.model.Node
import io.github.HanJason233.chimera.shared.model.ProxyCore
import io.github.HanJason233.chimera.shared.model.ProxyMode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

internal class VpnFailoverMonitor(
    private val context: Context,
    private val controller: CoreSessionController,
    private val activeNode: () -> Node?,
    private val updateActiveFailoverNode: suspend (Node, ProxyMode, Long) -> Unit
) {
    fun start(
        serviceScope: CoroutineScope,
        preferences: FailoverPreferences,
        ticket: Long,
        primaryNode: Node,
        outboundNodes: List<Node>,
        proxyMode: ProxyMode,
        core: ProxyCore,
        loadedSettings: FailoverSettings,
        probeEndpoints: Map<String, LocalSocksEndpoint>
    ): Job = serviceScope.launch {
        preferences.failoverSettings.collectLatest { settings ->
            if (!controller.isCurrent(ticket)) return@collectLatest
            val settingsChanged = settings != loadedSettings
            if (!loadedSettings.detection.enabled || outboundNodes.size <= 1) {
                ServiceManager.notifyFailoverStatus(
                    when {
                        settingsChanged -> FailoverRuntimeState.DETECTING
                        loadedSettings.detection.enabled -> FailoverRuntimeState.NO_BACKUP
                        else -> FailoverRuntimeState.DISABLED
                    },
                    when {
                        settingsChanged -> "故障转移设置已更改，重连后生效"
                        !loadedSettings.detection.enabled -> "故障检测已关闭"
                        loadedSettings.transfer.strategy == null -> "请设置转移策略"
                        loadedSettings.transfer.strategy == FailoverTransferStrategy.SecondBestTestResult ->
                            "没有可用的第二名测速线路，请先完成 URL 测速"
                        else -> "转移策略中没有当前核心支持的备用节点"
                    },
                    primaryNode.id
                )
                return@collectLatest
            }

            if (outboundNodes.any { it.id !in probeEndpoints }) {
                ServiceManager.notifyFailoverStatus(
                    FailoverRuntimeState.NO_BACKUP,
                    "核心未准备好故障探测入口，请重连后重试",
                    primaryNode.id
                )
                return@collectLatest
            }

            coroutineScope {
                var current = primaryNode
                var consecutiveFailures = 0
                var activeProbeIndex = 0
                var primaryRecoverySuccesses = 0
                var warmupAttemptedFor: String? = null
                var warmupJob: Deferred<Node?>? = null
                var warmedCandidate: Node? = null
                var switchNoticeShownFor: String? = null

                while (isActive && controller.isCurrent(ticket)) {
                    val cycleStartedAt = SystemClock.elapsedRealtime()
                    val session = controller.current ?: break
                    val selectedTag = withContext(Dispatchers.IO) {
                        session.selectedOutboundTag()
                    }
                    val selectedNode = outboundNodes.mapIndexed { index, node ->
                        outboundTag(core, node, index) to node
                    }.firstOrNull { it.first == selectedTag }?.second ?: activeNode() ?: current

                    if (selectedNode.id != current.id) {
                        current = selectedNode
                        consecutiveFailures = 0
                        activeProbeIndex = 0
                        primaryRecoverySuccesses = 0
                        warmupJob?.cancel()
                        warmupJob = null
                        warmedCandidate = null
                        warmupAttemptedFor = null
                        switchNoticeShownFor = null
                        updateActiveFailoverNode(selectedNode, proxyMode, ticket)
                    }

                    // 只探测当前出站。处于备用节点时，额外探测主节点用于自动恢复。
                    // 正常时使用首项周期探测；失败后依次使用第二、第三项的等待时间与参数重试。
                    val probeStep = loadedSettings.detection.probeStep(activeProbeIndex)
                    val activeProbe = async {
                        probeFailoverNode(current, probeEndpoints, probeStep)
                    }
                    val primaryProbe = if (current.id != primaryNode.id) {
                        async { probeFailoverNode(primaryNode, probeEndpoints, probeStep) }
                    } else null
                    val activeHealthy = activeProbe.await()

                    // 当前节点首次 204 探测失败时立即预检备用线路。
                    if (!activeHealthy && warmupAttemptedFor != current.id) {
                        warmupAttemptedFor = current.id
                        warmedCandidate = null
                        warmupJob?.cancel()
                        warmupJob = async {
                            probeFailoverCandidates(
                                activeNode = current,
                                outboundNodes = outboundNodes,
                                probeEndpoints = probeEndpoints,
                                settings = loadedSettings
                            )
                        }
                    }

                    val primaryHealthy = primaryProbe?.await()
                    if (warmupJob?.isCompleted == true) {
                        warmedCandidate = warmupJob.await()
                        warmupJob = null
                    }

                    if (activeHealthy) {
                        consecutiveFailures = 0
                        activeProbeIndex = 0
                        warmupAttemptedFor = null
                        switchNoticeShownFor = null
                        warmupJob?.cancel()
                        warmupJob = null
                        warmedCandidate = null

                        if (current.id == primaryNode.id) {
                            primaryRecoverySuccesses = 0
                            ServiceManager.notifyFailoverStatus(
                                FailoverRuntimeState.MONITORING,
                                if (settingsChanged) {
                                    "主节点正常，设置更改将在重连后生效"
                                } else {
                                    "正在检测当前节点：${primaryNode.name}"
                                },
                                primaryNode.id
                            )
                        } else {
                            if (primaryHealthy == true) primaryRecoverySuccesses++
                            else primaryRecoverySuccesses = 0

                            if (primaryRecoverySuccesses >= FailoverDetectionSettings.CONSECUTIVE_FAILURE_THRESHOLD) {
                                if (selectFailoverNode(primaryNode, outboundNodes, core, proxyMode, ticket)) {
                                    current = primaryNode
                                    primaryRecoverySuccesses = 0
                                    consecutiveFailures = 0
                                    activeProbeIndex = 0
                                    warmupAttemptedFor = null
                                    ServiceManager.notifyFailoverStatus(
                                        FailoverRuntimeState.MONITORING,
                                        "主节点已恢复，已切回：${primaryNode.name}",
                                        primaryNode.id
                                    )
                                }
                            } else {
                                ServiceManager.notifyFailoverStatus(
                                    FailoverRuntimeState.USING_BACKUP,
                                    if (primaryRecoverySuccesses > 0) {
                                        "当前使用备用节点：${current.name}；正在确认主节点恢复"
                                    } else {
                                        "当前使用备用节点：${current.name}；VPN 隧道保持运行"
                                    },
                                    current.id
                                )
                            }
                        }
                    } else {
                        // 按当前探测序号累计失败次数，第三次失败后确认故障并切换。
                        val failedProbeIndex = activeProbeIndex
                        consecutiveFailures = failedProbeIndex + 1
                        primaryRecoverySuccesses = 0
                        val allProbesFailed = consecutiveFailures >=
                            FailoverDetectionSettings.CONSECUTIVE_FAILURE_THRESHOLD
                        val message = if (!allProbesFailed) {
                            if (current.id == primaryNode.id) {
                                "主节点第${consecutiveFailures}次 204 探测失败，正在预检备用线路"
                            } else {
                                "备用节点第${consecutiveFailures}次 204 探测失败"
                            }
                        } else {
                            "当前节点连续三次 204 探测失败，正在切换出站"
                        }
                        ServiceManager.notifyFailoverStatus(
                            FailoverRuntimeState.SWITCHING,
                            if (settingsChanged) "$message；设置更改将在重连后生效" else message,
                            current.id
                        )

                        if (allProbesFailed) {
                            if (switchNoticeShownFor != current.id) {
                                switchNoticeShownFor = current.id
                                showFailoverToast("当前节点连续三次 204 探测失败，正在进行故障转移")
                            }
                            val candidate = warmedCandidate ?: warmupJob?.await()
                            if (candidate != null && candidate.id != current.id) {
                                if (selectFailoverNode(candidate, outboundNodes, core, proxyMode, ticket)) {
                                    current = candidate
                                    consecutiveFailures = 0
                                    activeProbeIndex = 0
                                    primaryRecoverySuccesses = 0
                                    warmupAttemptedFor = null
                                    warmupJob = null
                                    warmedCandidate = null
                                    ServiceManager.notifyFailoverStatus(
                                        FailoverRuntimeState.USING_BACKUP,
                                        "已切换到可用节点：${candidate.name}；VPN 隧道保持运行",
                                        candidate.id
                                    )
                                } else {
                                    ServiceManager.notifyFailoverStatus(
                                        FailoverRuntimeState.ERROR,
                                        "核心切换到 ${candidate.name} 失败",
                                        current.id
                                    )
                                }
                            } else {
                                ServiceManager.notifyFailoverStatus(
                                    FailoverRuntimeState.NO_BACKUP,
                                    "备用线路预检失败，没有可用线路",
                                    current.id
                                )
                            }
                            // 本轮三次探测结束后重新开始周期检测。
                            consecutiveFailures = 0
                            activeProbeIndex = 0
                        } else {
                            activeProbeIndex = failedProbeIndex + 1
                        }
                    }

                    val elapsed = SystemClock.elapsedRealtime() - cycleStartedAt
                    val nextIntervalMs = loadedSettings.detection
                        .probeStep(activeProbeIndex).intervalSeconds * 1_000L
                    val nextDelayMs = if (activeHealthy) {
                        (nextIntervalMs - elapsed).coerceAtLeast(0L)
                    } else {
                        nextIntervalMs
                    }
                    delay(nextDelayMs)
                }
            }
        }
    }

    private suspend fun probeFailoverNode(
        node: Node,
        probeEndpoints: Map<String, LocalSocksEndpoint>,
        probeStep: FailoverProbeStepSettings
    ): Boolean = withContext(Dispatchers.IO) {
        val endpoint = probeEndpoints[node.id] ?: return@withContext false
        try {
            Socks5HttpProbe.probeHttpStatusCode(
                endpoint,
                probeStep.probeUrl,
                probeStep.timeoutMs
            ) == 204
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun probeFailoverCandidates(
        activeNode: Node,
        outboundNodes: List<Node>,
        probeEndpoints: Map<String, LocalSocksEndpoint>,
        settings: FailoverSettings
    ): Node? = coroutineScope {
        val candidates = outboundNodes.filter { it.id != activeNode.id && it.id in probeEndpoints }.shuffled()
        if (candidates.isEmpty()) return@coroutineScope null

        val nextCandidate = AtomicInteger()
        val winner = CompletableDeferred<Node?>()
        val workers = List(minOf(8, candidates.size)) {
            launch {
                while (isActive && !winner.isCompleted) {
                    val index = nextCandidate.getAndIncrement()
                    if (index >= candidates.size) break
                    val candidate = candidates[index]
                    if (probeFailoverNode(
                            candidate,
                            probeEndpoints,
                            settings.detection.firstProbe
                        )
                    ) {
                        winner.complete(candidate)
                    }
                }
            }
        }
        launch {
            workers.joinAll()
            winner.complete(null)
        }
        val candidate = winner.await()
        workers.forEach { it.cancel() }
        candidate
    }

    private fun outboundTag(core: ProxyCore, node: Node, index: Int): String = when (core) {
        ProxyCore.SING_BOX -> node.id
        ProxyCore.XRAY -> XrayVpnConfig.failoverOutboundTag(index)
    }

    private suspend fun selectFailoverNode(
        node: Node,
        outboundNodes: List<Node>,
        core: ProxyCore,
        proxyMode: ProxyMode,
        ticket: Long
    ): Boolean {
        val session = controller.current ?: return false
        val index = outboundNodes.indexOfFirst { it.id == node.id }
        if (index < 0) return false
        val tag = outboundTag(core, node, index)
        val selected = withContext(Dispatchers.IO) { session.selectOutboundTag(tag) }
        if (!selected) return false

        repeat(20) {
            if (withContext(Dispatchers.IO) { session.selectedOutboundTag() } == tag) {
                updateActiveFailoverNode(node, proxyMode, ticket)
                showFailoverToast("已切换到节点：${node.name}，VPN 隧道保持运行")
                return true
            }
            delay(100)
        }
        return false
    }

    private suspend fun showFailoverToast(message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }
}
