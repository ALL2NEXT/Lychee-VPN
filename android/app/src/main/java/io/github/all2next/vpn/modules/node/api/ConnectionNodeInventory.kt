package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.PolicySettings
import kotlinx.coroutines.flow.Flow

internal interface ConnectionNodeInventory {
    suspend fun load(settings: PolicySettings, standaloneId: String?): PolicyPool
    fun observe(standaloneId: String?): Flow<Pair<PolicyPool, PolicySettings>>
    suspend fun saveDirect(id: String, group: io.github.all2next.vpn.shared.model.NodeGroupKey)
    suspend fun saveSelectors(selectors: Map<String, String>)
}
