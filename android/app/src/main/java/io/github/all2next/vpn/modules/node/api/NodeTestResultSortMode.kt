package io.github.all2next.vpn.modules.node.api

internal enum class NodeTestResultSortMode {
    TCPING_LATENCY,
    URL_TEST_LATENCY,
    PACKET_LOSS,
    LINK_LOSS,
    JITTER,
    DOWNLOAD_BANDWIDTH
}
