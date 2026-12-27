package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.shared.model.*
import kotlin.math.ceil

internal val PolicyGroup.typeLabel get() = if (automatic) "URLTest" else "Selector"

internal fun PolicyPool.memberName(tag: String?): String? =
    groups[tag]?.title ?: nodes[tag]?.getDisplayName()

// Only GLOBAL and its direct groups have headers. Country URLTests are member cards.
internal fun PolicyPool.listGroups(query: String): List<PolicyGroup> {
    val root = groups[GLOBAL_SELECTOR] ?: return emptyList()
    val headers = listOf(root) + root.members.mapNotNull(groups::get)
    val filter = query.trim()
    if (filter.isEmpty()) return headers

    val matches = mutableSetOf<String>()
    for (group in groups.values) {
        if (group.title.contains(filter, true) || group.countryCode?.contains(filter, true) == true ||
            group.typeLabel.contains(filter, true)) matches += group.tag
    }
    for ((tag, node) in nodes) {
        if (node.name.contains(filter, true) || node.getConnectionGroupName().contains(filter, true)) matches += tag
    }
    return headers.mapNotNull { group ->
        if (group.tag in matches) group
        else group.members.filter(matches::contains).takeIf { it.isNotEmpty() }?.let { group.copy(members = it) }
    }
}

internal fun PolicyPool.listChoices(settings: PolicySettings, runtime: PolicyRuntime?): Map<String, String> {
    if (runtime != null) return if (runtime.reachable) runtime.selectors + runtime.automatic else emptyMap()
    return initialSelectors(settings)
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
