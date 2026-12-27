package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.PolicyPool

internal fun selectedPolicyGroupName(pool: PolicyPool, choices: Map<String, String>): String {
    val tag = choices[GLOBAL_SELECTOR]?.takeUnless { it == GLOBAL_SELECTOR }
        ?: return "暂无可用策略"
    val group = pool.groups[tag]
    val visible = if (group?.automatic == true) {
        pool.groups.values.firstOrNull { !it.automatic && tag in it.members }
    } else {
        group
    }
    return visible?.title ?: pool.nodes[tag]?.getDisplayName() ?: "暂无可用策略"
}
