package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.Node

/** Pure UI state for the virtual URLTest card. It is never persisted as a node. */
internal data class UrlTestCardState(
    val selected: Boolean,
    val actualNodeName: String?,
    val delay: Int?,
    val templateNode: Node?
)

internal fun ConnectionRuntime.delayForNodeTag(tag: String?): Int? = when {
    !reachable || tag == null -> null
    tag in unavailable -> -2
    else -> delays[tag]
}
