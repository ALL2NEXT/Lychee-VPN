package io.github.all2next.vpn.modules.connection.api

internal enum class ConnectionProblem(val message: String) {
    EMPTY_ALLOWLIST("请在分流设置的应用分流白名单中至少选择一个应用"),
    MODE_FAILED("路由模式切换失败，请检查当前模式"),
    SWITCH_FAILED("策略切换失败，请检查当前配置"),
    NO_NODES("没有可用节点，请检查订阅或选择其他分组"),
    NO_NETWORK("网络不可用，请检查 Wi-Fi 或移动数据后重试"),
    PERMISSION_DENIED("未授予 VPN 权限，请重试并允许连接"),
    SERVICE_START_FAILED("无法启动 VPN 服务，请重试"),
    VPN_INIT_FAILED("无法初始化 VPN 接口，请重试"),
    CORE_INIT_FAILED("无法启动连接内核，请重试或选择其他节点"),
    INTERRUPTED("VPN 连接意外中断，可重新连接"),
    TIMED_OUT("连接超时，请重试或选择其他节点"),
    CANCELLED("已取消连接"),
    UNKNOWN("连接操作失败，请重试")
}

internal data class ConnectionFeedback(val requestId: Long, val problem: ConnectionProblem, val detail: String? = null) {
    val message: String get() = detail?.let { problem.message + "\n" + it } ?: problem.message
}
