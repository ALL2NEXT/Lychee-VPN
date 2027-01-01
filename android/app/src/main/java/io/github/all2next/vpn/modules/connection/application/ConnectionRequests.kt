package io.github.all2next.vpn.modules.connection.application

import android.util.Log
import io.github.all2next.vpn.modules.connection.api.ConnectionFeedback
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.modules.node.api.NodeSelection
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Coordinates Activity-scoped preflight. The service owns teardown after dispatch. */
internal class ConnectionRequests(
    private val scope: CoroutineScope,
    private val lifecycle: ConnectionLifecycle,
    private val nodes: NodeSelection,
    private val networkAvailable: () -> Boolean,
    private val awaitOriginalIp: suspend () -> Unit,
    private val proxyMode: () -> ProxyMode,
    private val startVpn: (Long, ConnectionTarget) -> Unit
) {

    private var job: Job? = null
    private var lastRequest: Pair<Long, ConnectionTarget>? = null
    private val _permissionRequest = MutableStateFlow<Long?>(null)
    val permissionRequest = _permissionRequest.asStateFlow()
    private var permissionResult: CompletableDeferred<ConnectionProblem?>? = null

    fun connect(node: Node? = null) {
        val target = node?.let {
            val group = it.subscriptionSourceId?.takeIf(String::isNotBlank)?.let { source ->
                if (it.source == io.github.all2next.vpn.shared.model.NodeSource.SUBSCRIPTION) {
                    NodeGroupKey.Subscription(source)
                } else {
                    NodeGroupKey.Imported(source)
                }
            }
            ConnectionTarget(group, nodeId = it.id, automatic = false)
        } ?: ConnectionTarget()
        begin(target, allowConnected = node != null)
    }

    fun switchConnection(target: ConnectionTarget) {
        if (lifecycle.vpnState.value == VpnState.CONNECTED) {
            if (!lifecycle.switchLoaded(target)) {
                lifecycle.report(ConnectionProblem.SWITCH_FAILED)
            }
        }
    }

    fun selectNode(node: Node, group: NodeGroupKey) {
        val target = ConnectionTarget(group, nodeId = node.id, automatic = false)
        val state = lifecycle.vpnState.value
        if (state == VpnState.PREPARING || state == VpnState.CONNECTING) {
            val previous = lastRequest?.takeIf { it.first == lifecycle.revision }?.second
            if (previous?.nodeId == node.id && previous.group == group) return
            val superseded = job
            lifecycle.stopConnection()
            superseded?.cancel()
        }
        beginAfterStop(target)
    }

    fun retry(feedback: ConnectionFeedback) {
        if (lifecycle.feedback.value != feedback) return
        val target = lastRequest?.takeIf { it.first == feedback.requestId }?.second ?: ConnectionTarget()
        if (lifecycle.vpnState.value == VpnState.CONNECTED && !target.hasExplicitSelection) {
            restart()
        } else {
            beginAfterStop(target)
        }
    }

    private fun beginAfterStop(target: ConnectionTarget) {
        if (lifecycle.vpnState.value == VpnState.DISCONNECTING) {
            job?.cancel()
            job = scope.launch {
                lifecycle.vpnState.first { it != VpnState.DISCONNECTING }
                job = null
                begin(target, allowConnected = target.hasExplicitSelection || target.group != null)
            }
        } else {
            begin(target, allowConnected = target.hasExplicitSelection || target.group != null)
        }
    }

    private fun begin(target: ConnectionTarget, allowConnected: Boolean = false) {
        if (allowConnected && lifecycle.switchLoaded(target)) {
            lastRequest = lifecycle.revision to target
            return
        }
        val needsOriginalIp = lifecycle.vpnState.value == VpnState.DISCONNECTED
        val id = lifecycle.beginPreparation(allowConnected) ?: return
        lastRequest = id to target
        job?.cancel()
        job = scope.launch {
            try {
                val resolvedTarget = target.takeIf { it.group != null || it.nodeId != null }
                    ?: nodes.connectionTargetForConnection()
                    ?: target
                if (resolvedTarget.group != null) {
                    nodes.saveConnectionTarget(resolvedTarget)
                }
                val node = withTimeout(ConnectionLifecycle.CONNECTION_TIMEOUT_MS) {
                    if (proxyMode() != ProxyMode.DIRECT) nodes.selectedNodeForConnection() else null
                }
                if (node == null && proxyMode() != ProxyMode.DIRECT) {
                    lifecycle.finishPreparation(id, ConnectionProblem.NO_NODES)
                    return@launch
                }
                if (!checkNetwork(id) || !lifecycle.isPreparing(id)) return@launch
                val problem = awaitVpnPermission(id)
                if (problem != null) {
                    lifecycle.finishPreparation(id, problem)
                    return@launch
                }
                if (!lifecycle.isPreparing(id) || !checkNetwork(id)) return@launch
                val preparation = currentCoroutineContext()[Job]
                lifecycle.armDeadline(id) { preparation?.cancel() }
                if (needsOriginalIp) awaitOriginalIp()
                if (!lifecycle.isPreparing(id) || !checkNetwork(id)) return@launch
                if (resolvedTarget.group != null && node != null &&
                    resolvedTarget.automatic != true
                ) {
                    nodes.saveSelectedNode(node.id, resolvedTarget.group)
                }
                currentCoroutineContext().ensureActive()
                if (lifecycle.isPreparing(id)) startVpn(id, resolvedTarget)
            } catch (_: TimeoutCancellationException) {
                lifecycle.finishPreparation(id, ConnectionProblem.TIMED_OUT)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("ConnectionRequests", "Connection preparation failed (${error.javaClass.simpleName})")
                lifecycle.finishPreparation(id, ConnectionProblem.UNKNOWN)
            } finally {
                lifecycle.finishPreparation(id)
            }
        }
    }

    private fun checkNetwork(id: Long): Boolean {
        if (networkAvailable()) return true
        lifecycle.finishPreparation(id, ConnectionProblem.NO_NETWORK)
        return false
    }

    private suspend fun awaitVpnPermission(id: Long): ConnectionProblem? {
        val result = CompletableDeferred<ConnectionProblem?>()
        permissionResult = result
        _permissionRequest.value = id
        return try {
            result.await()
        } finally {
            if (_permissionRequest.value == id) {
                _permissionRequest.value = null
                permissionResult = null
            }
        }
    }

    fun permissionResolved(id: Long, problem: ConnectionProblem?) {
        if (_permissionRequest.value != id || !lifecycle.isPreparing(id)) return
        val result = permissionResult
        permissionResult = null
        _permissionRequest.value = null
        result?.complete(problem)
    }

    fun restart() {
        if (lifecycle.vpnState.value != VpnState.CONNECTED) return
        lifecycle.runtime.value?.rebuildTarget()?.let(lifecycle::switchLoaded)
    }

    fun cancel() {
        lifecycle.cancelConnection()
        job?.cancel()
    }

    fun disconnect() {
        if (lifecycle.vpnState.value == VpnState.CONNECTED) lifecycle.stopConnection()
    }
}
