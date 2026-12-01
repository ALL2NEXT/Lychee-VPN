package io.github.all2next.vpn.modules.connection.api

import android.content.Intent

/** The host application supplies the foreground notification's activity destination. */
internal interface VpnNotificationDestination {
    fun vpnNotificationIntent(): Intent
}
