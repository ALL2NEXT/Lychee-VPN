package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeConnectionGroupNameTest {
    private val node = Node(
        "jp", "东京线路", NodeType.SOCKS, "example.org", 1080,
        "socks://example.org:1080", country = "JP"
    )
    private val group = NodeGroupKey.Region("JP")
    private val pool = ConnectionPool.fromNodes(group, "日本", listOf(node))

    @Test fun showsGroupAndMarksLiveUrlTestMode() {
        assertEquals("日本 · 自动", selectedConnectionGroupName(pool, null))
        assertEquals(
            "日本 · 自动",
            selectedConnectionGroupName(
                pool,
                ConnectionRuntime(pool, AUTO_OUTBOUND_TAG, automaticExit = pool.nodes.keys.single())
            )
        )
    }

    @Test fun runningRuntimeControlsTheDisplayedGroup() {
        val runtimePool = pool.copy(groupName = "全球")
        assertEquals(
            "全球",
            selectedConnectionGroupName(
                pool,
                ConnectionRuntime(runtimePool, runtimePool.nodes.keys.single())
            )
        )
        assertEquals("暂无可用分组", selectedConnectionGroupName(ConnectionPool.EMPTY, null))
    }
}
