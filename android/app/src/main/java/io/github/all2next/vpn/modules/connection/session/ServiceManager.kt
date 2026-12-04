package io.github.all2next.vpn.modules.connection.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.model.FailoverRuntimeState
import io.github.all2next.vpn.shared.model.FailoverRuntimeStatus

/**
 * VPN服务管理器 - 单例
 */
internal object ServiceManager {
    val runtimeMonitor = RuntimeMonitor()
    
    private val _vpnState = MutableStateFlow(VpnState.DISCONNECTED)
    val vpnState: StateFlow<VpnState> = _vpnState.asStateFlow()
    
    private val _currentNode = MutableStateFlow<Node?>(null)
    val currentNode: StateFlow<Node?> = _currentNode.asStateFlow()
    
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _failoverStatus = MutableStateFlow(FailoverRuntimeStatus())
    val failoverStatus: StateFlow<FailoverRuntimeStatus> = _failoverStatus.asStateFlow()
    
    // 移动网络提醒
    private val _cellularWarning = MutableStateFlow<String?>(null)
    val cellularWarning: StateFlow<String?> = _cellularWarning.asStateFlow()

    private val _networkRevision = MutableStateFlow(0L)
    val networkRevision: StateFlow<Long> = _networkRevision.asStateFlow()

    fun notifyNetworkChanged() {
        _networkRevision.value = _networkRevision.value + 1L
    }
    
    fun notifyStartRequested(node: Node) {
        _vpnState.value = VpnState.CONNECTING
        _currentNode.value = node
        _errorMessage.value = null
    }

    fun notifyStopRequested() {
        _vpnState.value = VpnState.DISCONNECTING
    }

    /**
     * 通知状态变化（由BoxVpnService调用）
     */
    fun notifyStateChange(isRunning: Boolean) {
        if (isRunning) {
            _vpnState.value = VpnState.CONNECTED
        } else {
            if (_vpnState.value == VpnState.CONNECTING && _currentNode.value != null) {
                return
            }
            _vpnState.value = VpnState.DISCONNECTED
            _currentNode.value = null
        }
    }

    /** Keep the session node while the service tears down for an internal reload. */
    fun notifyRestarting() {
        if (_currentNode.value != null) {
            _vpnState.value = VpnState.CONNECTING
        }
    }

    fun notifyConnected(node: Node) {
        _currentNode.value = node
        _vpnState.value = VpnState.CONNECTED
    }

    fun notifyStopped() {
        _vpnState.value = VpnState.DISCONNECTED
        _currentNode.value = null
        notifyFailoverStatus(FailoverRuntimeState.DISABLED, "VPN 已断开")
    }
    
    /**
     * 通知错误（由BoxVpnService调用）
     */
    fun notifyError(message: String) {
        _errorMessage.value = message
        _vpnState.value = VpnState.DISCONNECTED
        _currentNode.value = null
    }

    fun notifyFailoverStatus(
        state: FailoverRuntimeState,
        message: String,
        activeNodeId: String? = _currentNode.value?.id
    ) {
        _failoverStatus.value = FailoverRuntimeStatus(state, message, activeNodeId)
    }
    
    /**
     * 清除错误消息
     */
    fun clearError() {
        _errorMessage.value = null
    }
    
    /**
     * 通知切换到移动网络（由 VPN 服务调用）
     */
    fun notifyCellularNetwork() {
        if (_vpnState.value == VpnState.CONNECTED || _vpnState.value == VpnState.CONNECTING) {
            _cellularWarning.value = "使用移动网络中，请注意流量消耗"
        }
    }
    
    /**
     * 清除移动网络提醒
     */
    fun clearCellularWarning() {
        _cellularWarning.value = null
    }
    
}
