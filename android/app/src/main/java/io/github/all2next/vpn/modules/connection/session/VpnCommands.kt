package io.github.all2next.vpn.modules.connection.session

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import io.github.all2next.vpn.shared.model.PolicyTarget
import io.github.all2next.vpn.shared.model.ProxyMode
import kotlinx.coroutines.CancellationException

internal object VpnCommands {
    fun startVpn(context: Context, requestId: Long, node: PolicyTarget, proxyMode: ProxyMode) {
        val connection = ServiceManager.connection
        if (!connection.dispatchStart(requestId, node)) return
        try {
            val intent = Intent(context, BoxVpnService::class.java).apply {
                action = VpnServiceIntent.ACTION_START
                putExtra(VpnServiceIntent.EXTRA_REQUEST_ID, requestId)
                putExtra(VpnServiceIntent.EXTRA_PROXY_MODE, proxyMode.name)
            }
            val service = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            checkNotNull(service)
        } catch (cancelled: CancellationException) {
            connection.launchFailed(requestId)
            throw cancelled
        } catch (error: Exception) {
            Log.w("VpnCommands", "Foreground service dispatch failed (${error.javaClass.simpleName})")
            connection.launchFailed(requestId)
        }
    }
}
