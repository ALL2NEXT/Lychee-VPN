package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.GLOBAL_AUTO
import io.github.all2next.vpn.shared.model.GLOBAL_MANUAL
import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.outboundTag
import org.junit.Assert.assertEquals
import org.junit.Test

class HomePolicyNameTest {
    private val node = Node(
        "jp", "东京线路", NodeType.SOCKS, "example.org", 1080,
        "socks://example.org:1080", country = "JP"
    )
    private val pool = buildPolicyPool(listOf(node))
    private val japan = "policy-country-JP"

    @Test fun resolvesVisibleGroupsWithoutShowingGlobalAsItsName() {
        assertEquals(
            "全球",
            selectedPolicyGroupName(
                pool,
                mapOf(GLOBAL_SELECTOR to GLOBAL_MANUAL, GLOBAL_MANUAL to GLOBAL_AUTO)
            )
        )
        assertEquals(
            "全球",
            selectedPolicyGroupName(
                pool,
                mapOf(GLOBAL_SELECTOR to GLOBAL_MANUAL, GLOBAL_MANUAL to node.outboundTag)
            )
        )
        assertEquals(
            "日本",
            selectedPolicyGroupName(
                pool,
                mapOf(GLOBAL_SELECTOR to japan, japan to "$japan-auto")
            )
        )
        assertEquals(
            "暂无可用策略",
            selectedPolicyGroupName(pool, mapOf(GLOBAL_SELECTOR to GLOBAL_SELECTOR))
        )
        assertEquals(
            "全球",
            selectedPolicyGroupName(pool, mapOf(GLOBAL_SELECTOR to GLOBAL_AUTO))
        )
    }
}
