package io.github.all2next.vpn.modules.connection.session

import android.content.Context
import android.content.Intent
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyMode

internal object VpnCommands {
    /**
     * 启动VPN连接
     */
    fun startVpn(context: Context, node: Node, proxyMode: ProxyMode) {
        ServiceManager.notifyStartRequested(node)

        val intent = Intent(context, BoxVpnService::class.java).apply {
            action = VpnServiceIntent.ACTION_START
            putExtra(VpnServiceIntent.EXTRA_NODE_RAW_LINK, node.getRawLinkPlain())
            putExtra(VpnServiceIntent.EXTRA_NODE_NAME, node.name)
            putExtra(VpnServiceIntent.EXTRA_NODE_GROUP_NAME, node.getConnectionGroupName())
            putExtra(VpnServiceIntent.EXTRA_PROXY_MODE, proxyMode.name)
        }

        // 使用 startForegroundService 启动前台服务
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    /**
     * 停止VPN连接
     */
    fun stopVpn(context: Context) {
        ServiceManager.notifyStopRequested()

        val intent = Intent(context, BoxVpnService::class.java).apply {
            action = VpnServiceIntent.ACTION_STOP
        }

        context.startService(intent)
    }
}
