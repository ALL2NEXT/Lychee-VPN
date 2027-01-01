package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime

internal fun selectedConnectionGroupName(
    pool: ConnectionPool,
    runtime: ConnectionRuntime?
): String {
    return runtime?.pool?.groupName?.takeIf(String::isNotBlank)
        ?: pool.groupName.takeIf(String::isNotBlank)
        ?: "暂无可用分组"
}
