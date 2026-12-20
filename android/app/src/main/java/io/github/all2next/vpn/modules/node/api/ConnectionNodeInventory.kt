package io.github.all2next.vpn.modules.node.api

import io.github.all2next.vpn.shared.model.Node

internal interface ConnectionNodeInventory {
    suspend fun findNode(raw: String, name: String): Node
}
