package io.github.all2next.vpn.modules.connection.api

/** 单个回显探针的结果；规范化地址用于合并格式不同但实际相同的 IP。 */
data class IpAddressProbeResult(
    val source: String,
    val address: String?,
    val normalizedAddress: String? = address,
    /** null 表示没有有效地址或本地网段库不可用。 */
    val cloudflare: Boolean? = null,
    val cdnProvider: String? = null
)

enum class IpAddressDetectionStatus {
    NOT_CHECKED,
    CHECKING,
    COMPLETE,
    FAILED,
    TIMED_OUT
}

/** 一次直连或 VPN 代理检测会话的稳定快照。 */
data class IpAddressSnapshot(
    val status: IpAddressDetectionStatus = IpAddressDetectionStatus.NOT_CHECKED,
    val ipv4Results: List<IpAddressProbeResult> = emptyList(),
    val ipv6Results: List<IpAddressProbeResult> = emptyList()
)

/** 连接前与连接后的地址分别保存，避免不同会话互相覆盖。 */
data class IpAddressDetectionState(
    val before: IpAddressSnapshot = IpAddressSnapshot(),
    val after: IpAddressSnapshot = IpAddressSnapshot()
)
