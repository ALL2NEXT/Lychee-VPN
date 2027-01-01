package io.github.all2next.vpn.shared.model

/** Internal outbound tags. Display names and subscription text never enter routing. */
const val PROXY_SELECTOR_TAG = "proxy"
const val AUTO_OUTBOUND_TAG = "auto"

internal val Node.outboundTag: String
    get() = if (source == NodeSource.SUBSCRIPTION && !subscriptionSourceId.isNullOrBlank()) {
        "official-$id"
    } else "node-$id"

/** One resolved connection group. Nodes are references to inventory rows, never copies. */
data class ConnectionGroup(
    val key: NodeGroupKey,
    val name: String,
    val nodes: List<Node>
) {
    fun nodeById(nodeId: String?): Node? = nodes.firstOrNull { it.id == nodeId }
}

/** The requested connection target is independent from what the running core reports. */
data class ConnectionTarget(
    val group: NodeGroupKey? = null,
    val nodeId: String? = null,
    val automatic: Boolean? = null,
    val reload: Boolean = false
) {
    val hasExplicitSelection: Boolean get() = nodeId != null || automatic != null
}

data class ConnectionSettings(
    val selectedGroup: NodeGroupKey? = null,
    val selectedNodeId: String? = null,
    val sources: Set<String>? = null,
    val test: SpeedTestSettings = SpeedTestSettings()
) {
    fun manualNodeId(group: NodeGroupKey?): String? =
        selectedNodeId.takeIf { group != null && group == selectedGroup }

    fun isAutomatic(group: NodeGroupKey?) = manualNodeId(group) == null

    fun withTarget(group: NodeGroupKey?, target: ConnectionTarget?): ConnectionSettings {
        if (group == null) return this
        val id = when {
            target == null || (target.group == null && !target.hasExplicitSelection) -> manualNodeId(group)
            target.automatic == true -> null
            else -> target.nodeId
        }
        return copy(selectedGroup = group, selectedNodeId = id)
    }
}

/**
 * The only nodes loaded by the running core. The runtime layout is:
 * selector(proxy) -> urltest(auto) + one outbound for every leaf node.
 */
data class ConnectionPool(
    val group: NodeGroupKey? = null,
    val groupName: String = "",
    val nodes: Map<String, Node> = emptyMap(),
    val automatic: Boolean = false,
    val selectedNodeId: String? = null
) {
    companion object {
        val EMPTY = ConnectionPool()

        fun single(node: Node) = ConnectionPool(
            nodes = mapOf(node.outboundTag to node),
            automatic = false,
            selectedNodeId = node.id
        )

        fun fromNodes(
            group: NodeGroupKey,
            groupName: String,
            nodes: List<Node>,
            automatic: Boolean = false,
            selectedNodeId: String? = null
        ): ConnectionPool {
            val unique = nodes.distinctBy(Node::id).associateBy(Node::outboundTag)
            if (unique.isEmpty()) return EMPTY
            val manualId = selectedNodeId?.takeIf { id -> !automatic && unique.values.any { it.id == id } }
            return ConnectionPool(
                group = group,
                groupName = groupName,
                nodes = unique,
                automatic = manualId == null,
                selectedNodeId = manualId
            ).also { it.validate() }
        }
    }

    val selectedNodeTag: String?
        get() = selectedNodeId?.let { id -> nodes.entries.firstOrNull { it.value.id == id }?.key }

    val defaultSelectorTarget: String
        get() = if (automatic) AUTO_OUTBOUND_TAG else selectedNodeTag ?: AUTO_OUTBOUND_TAG

    fun validate() {
        require(nodes.isNotEmpty()) { "连接分组没有可用节点" }
        require(nodes.values.distinctBy(Node::id).size == nodes.size) { "节点 ID 必须唯一" }
        require(nodes.keys.none { it in setOf(AUTO_OUTBOUND_TAG, PROXY_SELECTOR_TAG, "direct", "block") }) {
            "节点出站标签与保留标签冲突"
        }
        require(selectedNodeId == null || nodes.values.any { it.id == selectedNodeId }) {
            "选中节点不在当前分组"
        }
    }

    fun resolveSelector(target: ConnectionTarget): String {
        require(target.group == null || target.group == group) { "目标分组未加载" }
        return when {
            target.automatic == true -> AUTO_OUTBOUND_TAG
            target.nodeId != null -> nodes.entries.singleOrNull { it.value.id == target.nodeId }?.key
                ?: error("节点未加载或已变更")
            target.group != null -> AUTO_OUTBOUND_TAG
            else -> defaultSelectorTarget
        }
    }

    fun sameConfiguration(other: ConnectionPool): Boolean =
        group == other.group && nodes.size == other.nodes.size &&
            nodes.all { (tag, node) -> other.nodes[tag]?.sameOutbound(node) == true }
}

private fun Node.sameOutbound(other: Node) =
    id == other.id && type == other.type && server == other.server && port == other.port &&
        rawLink == other.rawLink && nodeSpecJson == other.nodeSpecJson

internal data class ConnectionRuntime(
    val pool: ConnectionPool,
    val selectorTarget: String,
    val automaticExit: String? = null,
    val delays: Map<String, Int> = emptyMap(),
    val unavailable: Set<String> = emptySet(),
    val pending: Boolean = false,
    val reachable: Boolean = true,
    val activeExits: Set<String> = emptySet()
) {
    val automatic: Boolean get() = selectorTarget == AUTO_OUTBOUND_TAG

    val exitTag: String?
        get() = when {
            selectorTarget == AUTO_OUTBOUND_TAG -> automaticExit
            selectorTarget in pool.nodes -> selectorTarget
            else -> null
        }

    fun exit(): Node? = if (reachable) exitTag?.let(pool.nodes::get) else null

    /** Preserve the currently effective choice when reloading changed candidates or core settings. */
    fun rebuildTarget() = ConnectionTarget(
        group = pool.group,
        nodeId = if (automatic) null else pool.nodes[selectorTarget]?.id,
        automatic = automatic,
        reload = true
    )
}
