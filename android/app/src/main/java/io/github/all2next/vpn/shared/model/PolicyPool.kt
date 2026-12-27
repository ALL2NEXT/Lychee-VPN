package io.github.all2next.vpn.shared.model

/** Tags are internal identifiers. Display names and subscription text never become routing targets. */
const val GLOBAL_SELECTOR = "proxy"
const val GLOBAL_AUTO = "policy-auto"
const val GLOBAL_MANUAL = "policy-manual"
internal const val COUNTRY_PREFIX = "policy-country-"
internal fun countrySelector(code: String) = "$COUNTRY_PREFIX$code"

internal val Node.outboundTag: String
    get() = if (source == NodeSource.SUBSCRIPTION && !subscriptionSourceId.isNullOrBlank()) {
        "official-$id"
    } else "node-$id"

internal data class PolicyGroup(
    val tag: String,
    val title: String,
    val members: List<String>,
    val automatic: Boolean = false
) {
    val countryCode: String?
        get() = if (!automatic && tag.startsWith(COUNTRY_PREFIX)) tag.removePrefix(COUNTRY_PREFIX) else null
}

/** A requested path is independent of what the running core has actually selected. */
internal data class PolicyTarget(
    val node: Node? = null,
    val group: NodeGroupKey? = null,
    val path: Map<String, String> = emptyMap(),
    val reload: Boolean = false
)

data class PolicySettings(
    val sources: Set<String>? = null,
    val saved: Map<String, String> = emptyMap(),
    val directNodeId: String? = null,
    val country: String? = null,
    val test: SpeedTestSettings = SpeedTestSettings(),
    val unfolded: Set<String> = emptySet()
)

internal data class PolicyPool(
    val nodes: Map<String, Node>,
    val groups: Map<String, PolicyGroup>
) {
    companion object {
        val EMPTY = PolicyPool(emptyMap(), emptyMap())
        fun single(node: Node) = PolicyPool(mapOf(GLOBAL_SELECTOR to node), emptyMap())
    }

    fun validate() {
        require(nodes.isNotEmpty() && nodes.values.distinctBy(Node::id).size == nodes.size)
        require(nodes.keys.none { it in groups || it == "direct" || it == "block" })
        if (groups.isEmpty()) {
            require(nodes.keys == setOf(GLOBAL_SELECTOR))
            return
        }
        require(groups[GLOBAL_SELECTOR]?.automatic == false)
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(tag: String) {
            if (tag in nodes || tag in visited) return
            val group = requireNotNull(groups[tag]) { "无效出站引用 $tag" }
            require(visiting.add(tag)) { "策略组循环引用 $tag" }
            require(group.tag == tag && (tag == GLOBAL_SELECTOR || tag.startsWith("policy-")))
            require(group.members.isNotEmpty() && group.members.distinct().size == group.members.size)
            if (group.automatic) require(group.members.all(nodes::containsKey))
            group.members.forEach(::visit)
            visiting.remove(tag)
            visited += tag
        }
        visit(GLOBAL_SELECTOR)
        require(visited.size == groups.size)
    }

    /** Selecting a visible group always restores its automatic branch; selecting a node pins it. */
    fun path(selector: String, member: String): Map<String, String> = buildMap {
        val group = groups.getValue(selector)
        require(!group.automatic && member in group.members)
        if (selector == GLOBAL_SELECTOR) {
            groups[member]?.automaticBranch()?.let { put(member, it) }
            put(GLOBAL_SELECTOR, member)
        } else {
            require(selector in groups.getValue(GLOBAL_SELECTOR).members)
            put(selector, member)
            put(GLOBAL_SELECTOR, selector)
        }
    }

    fun selection(target: PolicyTarget): Map<String, String> {
        val node = target.node
        if (node != null) {
            val tag = node.outboundTag
            require(nodes[tag]?.sameOutbound(node) == true) { "节点未加载或已变更" }
            return path(if (tag in groups.getValue(GLOBAL_SELECTOR).members) GLOBAL_SELECTOR else GLOBAL_MANUAL, tag)
        }
        val path = normalizePath(target.path)
        require(GLOBAL_SELECTOR in path)
        path.forEach { (key, member) ->
            val group = groups.getValue(key)
            require(!group.automatic && member in group.members) { "策略组成员已变更" }
        }
        return path
    }

    /** The list, home screen and VPN startup resolve the same preference snapshot. */
    fun initialSelectors(settings: PolicySettings, target: PolicyTarget? = null): Map<String, String> {
        val country = settings.country?.let(::countrySelector)
        val requested = when {
            target?.reload == true -> normalizePath(target.path)
            target != null && (target.node != null || target.path.isNotEmpty()) -> selection(target)
            settings.directNodeId != null -> nodes.values.firstOrNull { it.id == settings.directNodeId }
                ?.let { selection(PolicyTarget(it)) }.orEmpty()
            country != null && country in groups -> path(GLOBAL_SELECTOR, country)
            else -> emptyMap()
        }
        return defaults(normalizePath(settings.saved) + requested)
    }

    fun defaults(saved: Map<String, String>): Map<String, String> =
        normalizePath(saved).let { normalized ->
            groups.filterValues { !it.automatic }.mapValues { (tag, group) ->
                normalized[tag]?.takeIf { it in group.members } ?: group.members.first()
            }
        }

    fun selectedNode(tag: String, selectors: Map<String, String>, automatic: Map<String, String> = emptyMap()): Node? {
        var next = tag
        repeat(groups.size + 1) {
            nodes[next]?.let { return it }
            next = selectors[next] ?: automatic[next] ?: return null
        }
        return null
    }

    fun sameConfiguration(other: PolicyPool): Boolean =
        groups == other.groups && nodes.size == other.nodes.size &&
            nodes.all { (tag, node) -> other.nodes[tag]?.sameOutbound(node) == true }

    private fun PolicyGroup.automaticBranch(): String? =
        members.firstOrNull()?.takeIf { groups[it]?.automatic == true }

    /** Older builds selected GLOBAL_AUTO directly from the root selector. */
    private fun normalizePath(path: Map<String, String>): Map<String, String> {
        if (path[GLOBAL_SELECTOR] != GLOBAL_AUTO && GLOBAL_AUTO !in path) return path
        return buildMap {
            path.forEach { (tag, member) ->
                if (tag == GLOBAL_AUTO || tag == GLOBAL_SELECTOR) return@forEach
                if (tag == GLOBAL_MANUAL && path[GLOBAL_SELECTOR] == GLOBAL_AUTO) return@forEach
                put(tag, member)
            }
            if (path[GLOBAL_SELECTOR] == GLOBAL_AUTO) put(GLOBAL_MANUAL, GLOBAL_AUTO)
            path[GLOBAL_SELECTOR]?.let { root ->
                put(GLOBAL_SELECTOR, if (root == GLOBAL_AUTO) GLOBAL_MANUAL else root)
            }
        }
    }
}

private fun Node.sameOutbound(other: Node) =
    id == other.id && type == other.type && server == other.server && port == other.port &&
        rawLink == other.rawLink && nodeSpecJson == other.nodeSpecJson

internal data class PolicyRuntime(
    val pool: PolicyPool,
    val selectors: Map<String, String>,
    val automatic: Map<String, String>,
    val delays: Map<String, Int>,
    val unavailable: Set<String> = emptySet(),
    val pending: Boolean = false,
    val reachable: Boolean = true,
    val activeExits: Set<String> = emptySet()
) {
    val defaultGroup get() = selectors[GLOBAL_SELECTOR]

    /** Keep all valid choices on a rebuild, including session-only picks. */
    fun rebuildTarget() = PolicyTarget(
        node = pool.nodes[defaultGroup],
        path = selectors,
        reload = true
    )

    fun exit(tag: String = GLOBAL_SELECTOR): Node? =
        if (reachable) pool.selectedNode(tag, selectors, automatic) else null
}
