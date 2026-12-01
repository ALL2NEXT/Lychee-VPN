package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.BuildConfig

internal object VpnServiceIntent {
    const val ACTION_START = BuildConfig.APPLICATION_ID + ".START_VPN"
    const val ACTION_STOP = BuildConfig.APPLICATION_ID + ".STOP_VPN"
    const val ACTION_RESTART = BuildConfig.APPLICATION_ID + ".RESTART_VPN"
    const val ACTION_SET_PROXY_MODE = BuildConfig.APPLICATION_ID + ".SET_PROXY_MODE"
    const val EXTRA_NODE_RAW_LINK = "node_raw_link"
    const val EXTRA_NODE_NAME = "node_name"
    const val EXTRA_NODE_GROUP_NAME = "node_group_name"
    const val EXTRA_PROXY_MODE = "proxy_mode"
}
