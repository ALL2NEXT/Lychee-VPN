package io.github.all2next.vpn.modules.node.api

import android.content.Context
import io.github.all2next.vpn.modules.node.data.RoomConnectionNodeInventory

internal fun persistedConnectionNodes(context: Context): ConnectionNodeInventory =
    RoomConnectionNodeInventory(context.applicationContext)
