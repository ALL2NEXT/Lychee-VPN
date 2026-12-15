package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.modules.connection.api.ConnectionFeedback
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Main-thread state for both user requests and the in-process Android service. */
internal class ConnectionLifecycle(private val scope: CoroutineScope) {
    private val _vpnState = MutableStateFlow(VpnState.DISCONNECTED)
    val vpnState = _vpnState.asStateFlow()
    private val _currentNode = MutableStateFlow<Node?>(null)
    val currentNode = _currentNode.asStateFlow()
    private val _feedback = MutableStateFlow<ConnectionFeedback?>(null)
    val feedback = _feedback.asStateFlow()
    private val _serviceStop = MutableStateFlow<Long?>(null)
    val serviceStop = _serviceStop.asStateFlow()

    // A result restored by ActivityResult must not match a new attempt after process death.
    var revision = System.nanoTime()
        private set
    private var pendingNode: Node? = null
    private var serviceRequest: Long? = null
    private var readyRequest: Long? = null
    private var deadline: Job? = null

    fun beginPreparation(allowConnected: Boolean = false): Long? {
        val state = vpnState.value
        if (state != VpnState.DISCONNECTED && !(allowConnected && state == VpnState.CONNECTED)) return null
        val id = ++revision
        _feedback.value = null
        _vpnState.value = VpnState.PREPARING
        return id
    }

    fun isPreparing(id: Long) = revision == id && vpnState.value == VpnState.PREPARING

    fun finishPreparation(id: Long, problem: ConnectionProblem? = null) {
        if (isPreparing(id)) restoreState(problem)
    }

    fun armDeadline(id: Long, onTimeout: () -> Unit = {}) {
        check(isPreparing(id))
        deadline = scope.launch {
            delay(CONNECTION_TIMEOUT_MS)
            stopConnection(id, ConnectionProblem.TIMED_OUT)
            onTimeout()
        }
    }

    fun dispatchStart(id: Long, node: Node): Boolean {
        if (!isPreparing(id)) return false
        pendingNode = node
        _vpnState.value = VpnState.CONNECTING
        return true
    }

    fun acceptStart(id: Long): Node? {
        if (id != revision || vpnState.value != VpnState.CONNECTING) return null
        val node = pendingNode ?: return null
        acceptService(id)
        return node
    }

    fun launchFailed(id: Long) {
        if (revision == id && vpnState.value == VpnState.CONNECTING && serviceRequest != id) {
            restoreState(ConnectionProblem.SERVICE_START_FAILED)
        }
    }

    /** Notification reload and Android sticky/always-on restoration. */
    fun beginServiceStart(restore: Boolean): Long? {
        if (vpnState.value != (if (restore) VpnState.DISCONNECTED else VpnState.CONNECTED)) return null
        val id = beginPreparation(allowConnected = !restore) ?: return null
        armDeadline(id)
        acceptService(id)
        _vpnState.value = VpnState.CONNECTING
        return id
    }

    private fun acceptService(id: Long) {
        pendingNode = null
        serviceRequest = id
        readyRequest = null
        _currentNode.value = null
    }

    fun connected(id: Long, node: Node): Boolean {
        if (id != revision || id != serviceRequest || vpnState.value != VpnState.CONNECTING) return false
        clearDeadline()
        readyRequest = id
        _currentNode.value = node
        _vpnState.value = VpnState.CONNECTED
        return true
    }

    fun updateRunningNode(id: Long, node: Node) {
        if (readyRequest == id && vpnState.value != VpnState.DISCONNECTING) _currentNode.value = node
    }

    fun cancelConnection() {
        if (vpnState.value == VpnState.PREPARING || vpnState.value == VpnState.CONNECTING) {
            stopConnection(revision, ConnectionProblem.CANCELLED)
        }
    }

    fun stopConnection(id: Long = revision, problem: ConnectionProblem? = null) {
        if (id != revision) return
        when (vpnState.value) {
            VpnState.PREPARING -> finishPreparation(id, problem)
            VpnState.CONNECTING, VpnState.CONNECTED -> stopServiceOrRestore(problem)
            VpnState.DISCONNECTING, VpnState.DISCONNECTED -> Unit
        }
    }

    fun stopService(id: Long, problem: ConnectionProblem? = null, detail: String? = null) {
        if (id == serviceRequest && vpnState.value != VpnState.DISCONNECTING) stopServiceOrRestore(problem, detail)
    }

    private fun stopServiceOrRestore(problem: ConnectionProblem?, detail: String? = null) {
        val running = serviceRequest
        if (running == null) {
            restoreState(problem)
            return
        }
        clearDeadline()
        pendingNode = null
        if (problem != null) report(problem, detail)
        _vpnState.value = VpnState.DISCONNECTING
        _serviceStop.value = running
    }

    fun serviceEnded(id: Long, cleanupFailed: Boolean = false): Boolean {
        if (id != serviceRequest) return false
        serviceRequest = null
        readyRequest = null
        _currentNode.value = null
        if (_serviceStop.value == id) {
            _serviceStop.value = null
            restoreState(ConnectionProblem.UNKNOWN.takeIf { cleanupFailed && feedback.value == null })
        } else if (revision == id) {
            restoreState(ConnectionProblem.INTERRUPTED)
        }
        return true
    }

    fun report(problem: ConnectionProblem, detail: String? = null) {
        _feedback.value = ConnectionFeedback(revision, problem, detail)
    }

    fun dismiss(feedback: ConnectionFeedback) {
        _feedback.compareAndSet(feedback, null)
    }

    private fun restoreState(problem: ConnectionProblem?) {
        clearDeadline()
        pendingNode = null
        if (problem != null) report(problem)
        _vpnState.value = if (readyRequest != null) VpnState.CONNECTED else VpnState.DISCONNECTED
    }

    private fun clearDeadline() {
        deadline?.cancel()
        deadline = null
    }

    companion object {
        const val CONNECTION_TIMEOUT_MS = 15_000L
    }
}
