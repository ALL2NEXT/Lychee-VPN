package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.modules.subscription.api.NodeGroupingDetailRequest
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeGroupingDetailRequestTest {
    private val node = Node(
        id = "target", name = "Tokyo", type = NodeType.SOCKS, server = "example.org",
        port = 1080, rawLink = "socks://example.org:1080", country = "JP",
        subscriptionSourceId = "source", subscriptionSourceName = "Source"
    )
    private val region = NodeGroupKey.Region("JP")

    @Test fun keepsRegionWhenItContainsTheDisplayedNode() {
        val nodes = listOf(node.copy(id = "same-name"), node)
        assertEquals(
            NodeGroupingDetailRequest(region, "Japan", node.id),
            NodeGroupingDetailRequest.forCurrentNode(region, "Japan", node, nodes)
        )
    }

    @Test fun filteredRegionFallsBackToOfficialSource() {
        assertEquals(
            NodeGroupingDetailRequest(NodeGroupKey.Subscription("source"), "Source", node.id),
            NodeGroupingDetailRequest.forCurrentNode(region, "Japan", node, listOf(node.copy(id = "other")))
        )
    }

    @Test fun changedGroupDoesNotRedirectAwayFromActivePersonalNode() {
        val local = node.copy(source = NodeSource.LOCAL_GROUP)
        assertEquals(
            NodeGroupingDetailRequest(NodeGroupKey.Imported("source"), "Source", node.id),
            NodeGroupingDetailRequest.forCurrentNode(NodeGroupKey.Subscription("other"), "Other", local, emptyList())
        )
    }

    @Test fun absentNodePreservesGroupNavigation() {
        assertEquals(
            NodeGroupingDetailRequest(region, "Japan", null),
            NodeGroupingDetailRequest.forCurrentNode(region, "Japan", null, emptyList())
        )
        assertNull(NodeGroupingDetailRequest.forCurrentNode(null, "", null, emptyList()))
    }
}
