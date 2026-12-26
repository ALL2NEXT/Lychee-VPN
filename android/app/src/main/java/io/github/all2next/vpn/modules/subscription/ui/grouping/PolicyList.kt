package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.shared.model.*
import kotlin.math.ceil

internal val PolicyGroup.typeLabel get() = if (automatic) "URLTest" else "Selector"

internal fun PolicyPool.memberName(tag: String?): String? =
    groups[tag]?.title ?: nodes[tag]?.getDisplayName()

// Keep sibling order from the pool, placing each automatic group just after its selector.
internal fun PolicyPool.listGroups(query: String): List<PolicyGroup> {
    val order = groups.keys.withIndex().associate { it.value to it.index }
    val sorted = groups.values.sortedWith(compareBy<PolicyGroup> {
        when {
            it.tag == GLOBAL_SELECTOR -> 0
            it.tag == GLOBAL_AUTO || it.tag == GLOBAL_MANUAL -> 1
            it.tag.startsWith("policy-continent-") -> 2
            else -> 3
        }
    }.thenBy { order[it.tag.removeSuffix("-auto")] ?: order[it.tag] }.thenBy { it.automatic })
    val filter = query.trim()
    if (filter.isEmpty()) return sorted

    val matches = mutableSetOf<String>()
    for (group in sorted) {
        val code = group.tag.removeSuffix("-auto").substringAfterLast('-')
        if (group.title.contains(filter, true) || code.contains(filter, true) ||
            group.typeLabel.contains(filter, true)) matches += group.tag
    }
    for ((tag, node) in nodes) {
        if (node.name.contains(filter, true) || node.getConnectionGroupName().contains(filter, true)) matches += tag
    }
    return sorted.mapNotNull { group ->
        if (group.tag in matches) group
        else group.members.filter(matches::contains).takeIf { it.isNotEmpty() }?.let { group.copy(members = it) }
    }
}

internal fun PolicyPool.listChoices(settings: PolicySettings, runtime: PolicyRuntime?): Map<String, String> {
    if (runtime != null) return if (runtime.reachable) runtime.selectors + runtime.automatic else emptyMap()
    val direct = settings.directNodeId?.let { id -> nodes.values.find { it.id == id } }
    val country = groups["policy-country-${settings.country}"]
    val saved = when {
        direct != null -> selection(PolicyTarget(node = direct))
        settings.country != null && country != null -> path(country.tag, "${country.tag}-auto")
        else -> settings.saved
    }
    return defaults(saved)
}

// Selecting inside a selector only changes that group; ancestors and GLOBAL keep their own choices.
// sing-box URLTest cannot be pinned, so a URLTest tap selects the member through the owning selector
// at the same scope, never above it.
internal fun PolicyPool.cardPath(group: PolicyGroup, member: String): Map<String, String> {
    if (!group.automatic) return mapOf(group.tag to member)
    val owner = groups.values.single { !it.automatic && group.tag in it.members }
    val selector = if (member in owner.members) owner else owner.members.asSequence()
        .mapNotNull(groups::get).first { !it.automatic && member in it.members }
    return buildMap {
        if (selector !== owner) put(selector.tag, member)
        put(owner.tag, if (selector === owner) member else selector.tag)
    }
}

internal fun PolicyPool.selectedNode(tag: String, choices: Map<String, String>): Node? {
    var next = tag
    repeat(groups.size + 1) {
        nodes[next]?.let { return it }
        next = choices[next] ?: return null
    }
    return null
}

// Test the visible members' actual exits once. Without a live automatic choice, test its nodes
// independently, never treating a probe result as a selection.
internal fun PolicyPool.testTargets(members: List<String>, choices: Map<String, String>): List<Node> {
    val targets = linkedMapOf<String, Node>()
    val visited = mutableSetOf<String>()
    fun collect(tag: String) {
        if (!visited.add(tag)) return
        val node = nodes[tag]
        val selected = choices[tag]
        when {
            node != null -> targets[tag] = node
            selected != null -> collect(selected)
            else -> groups[tag]?.members?.forEach(::collect)
        }
    }
    members.forEach(::collect)
    return targets.values.toList()
}

internal fun policyColumns(width: Float, fontScale: Float): Int {
    val usable = width / fontScale.coerceAtLeast(1f)
    return if (usable < 248f) 1 else ceil(usable / 250f).toInt().coerceAtLeast(2)
}

internal fun PolicyGroup.rowCount(columns: Int) = (members.size + columns - 1) / columns

internal fun List<PolicyGroup>.itemIndex(
    header: String,
    member: String?,
    expanded: Collection<String>,
    columns: Int
): Int? {
    var index = 0
    for (group in this) {
        if (group.tag == header) {
            val position = group.members.indexOf(member)
            return if (position < 0 || header !in expanded) index else index + 1 + position / columns
        }
        index++
        if (group.tag in expanded) index += group.rowCount(columns)
    }
    return null
}
