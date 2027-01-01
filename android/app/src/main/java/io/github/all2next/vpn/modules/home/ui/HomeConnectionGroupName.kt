package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime

internal fun selectedConnectionGroupName(
    pool: ConnectionPool,
    runtime: ConnectionRuntime?
): String {
    val name = runtime?.pool?.groupName?.takeIf(String::isNotBlank)
        ?: pool.groupName.takeIf(String::isNotBlank)
        ?: "暂无可用分组"
    return if (runtime?.automatic ?: pool.automatic) "$name · 自动" else name
}
