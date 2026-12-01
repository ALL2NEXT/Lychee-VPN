package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.UnlockTestDefinition

internal enum class UnlockTestState {
    IDLE,
    TESTING,
    UNLOCKED,
    PARTIAL,
    BLOCKED,
    WARNING,
    ERROR,
    NOT_CONNECTED
}

internal data class UnlockTestResult(
    val definition: UnlockTestDefinition,
    val state: UnlockTestState = UnlockTestState.IDLE,
    val statusText: String = "等待检测",
    val description: String = "连接 VPN 后可检测当前节点的可用性。",
    val region: String = "",
    val delayMs: Int? = null
)
