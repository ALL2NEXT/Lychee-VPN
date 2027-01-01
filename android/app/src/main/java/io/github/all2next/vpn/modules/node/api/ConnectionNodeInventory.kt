package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.NodeGroupKey
import kotlinx.coroutines.flow.Flow

internal interface ConnectionNodeInventory {
    suspend fun load(
        settings: ConnectionSettings,
        target: ConnectionTarget? = null
    ): ConnectionPool

    fun observe(
        group: NodeGroupKey,
        standaloneId: String? = null
    ): Flow<Pair<ConnectionPool, ConnectionSettings>>

    suspend fun saveConnectionState(
        group: NodeGroupKey,
        nodeId: String?,
        automatic: Boolean
    )
}
