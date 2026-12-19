package io.github.all2next.vpn.modules.node.grouping.domain

import io.github.all2next.vpn.modules.node.api.NodeTestResultSortMode

import io.github.all2next.vpn.shared.model.Node

/** 根据选定的测试结果指标排列节点，未测和失败的结果排在后面。 */
internal object NodeTestResultOrdering {
    fun sort(nodes: List<Node>, mode: NodeTestResultSortMode, loss: Map<String, Float?> = emptyMap()): List<Node> =
        when (mode) {
            NodeTestResultSortMode.TCPING_LATENCY -> nodes.sortedWith(
                compareBy<Node> { it.tcpingLatency <= 0 }
                    .thenBy { it.tcpingLatency.takeIf { latency -> latency > 0 } ?: Int.MAX_VALUE }
                    .thenBy(Node::sortOrder)
            )

            NodeTestResultSortMode.URL_TEST_LATENCY -> nodes.sortedWith(
                compareBy<Node> { it.urlTestLatency <= 0 }
                    .thenBy { it.urlTestLatency.takeIf { latency -> latency > 0 } ?: Int.MAX_VALUE }
                    .thenBy(Node::sortOrder)
            )

            NodeTestResultSortMode.LINK_LOSS, NodeTestResultSortMode.JITTER, NodeTestResultSortMode.PACKET_LOSS -> nodes.sortedBy { node ->
                loss[node.id]?.takeIf { it >= 0f } ?: Float.POSITIVE_INFINITY
            }

            NodeTestResultSortMode.DOWNLOAD_BANDWIDTH -> nodes.sortedWith(
                compareBy<Node> { it.downloadMbps <= 0f }
                    .thenByDescending(Node::downloadMbps)
                    .thenBy(Node::sortOrder)
            )
        }
}
