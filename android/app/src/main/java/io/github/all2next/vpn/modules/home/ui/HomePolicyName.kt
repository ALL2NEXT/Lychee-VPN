package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.PolicyPool

internal fun selectedPolicyGroupName(pool: PolicyPool, choices: Map<String, String>): String {
    var tag = choices[GLOBAL_SELECTOR]?.takeUnless { it == GLOBAL_SELECTOR }
    val visited = mutableSetOf<String>()
    while (tag != null && visited.add(tag) && choices[tag] in pool.groups) {
        tag = choices[tag]?.takeUnless { it == GLOBAL_SELECTOR }
    }
    if (tag == null || tag == GLOBAL_SELECTOR) return "暂无可用策略"
    return pool.groups[tag]?.title ?: pool.nodes[tag]?.getDisplayName() ?: "暂无可用策略"
}
