package io.github.all2next.vpn.modules.connection.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.model.FailoverRuntimeState
import io.github.all2next.vpn.shared.model.FailoverRuntimeStatus

/**
 * VPN服务管理器 - 单例
 */
internal object ServiceManager {
    val runtimeMonitor = RuntimeMonitor()
    val connection = ConnectionLifecycle(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private val _failoverStatus = MutableStateFlow(FailoverRuntimeStatus())
    val failoverStatus: StateFlow<FailoverRuntimeStatus> = _failoverStatus.asStateFlow()
    
    // 移动网络提醒
    private val _cellularWarning = MutableStateFlow<String?>(null)
    val cellularWarning: StateFlow<String?> = _cellularWarning.asStateFlow()

    private val _networkRevision = MutableStateFlow(0L)
    val networkRevision: StateFlow<Long> = _networkRevision.asStateFlow()

    fun notifyNetworkChanged() {
        _networkRevision.update { it + 1 }
    }

    fun notifyFailoverStatus(
        state: FailoverRuntimeState,
        message: String,
        activeNodeId: String? = connection.currentNode.value?.id
    ) {
        _failoverStatus.value = FailoverRuntimeStatus(state, message, activeNodeId)
    }
    
    /**
     * 通知切换到移动网络（由 VPN 服务调用）
     */
    fun notifyCellularNetwork() {
        if (connection.vpnState.value == VpnState.CONNECTED || connection.vpnState.value == VpnState.CONNECTING) {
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
