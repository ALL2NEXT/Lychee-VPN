package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.shared.model.RoutingSettings
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.VpnInboundSettings

data class VpnRuntimeSettings(
    val proxyMode: ProxyMode,
    val hysteriaUpMbps: Int,
    val hysteriaDownMbps: Int,
    val lanInbound: LanInboundSettings = LanInboundSettings(),
    val dnsSettings: DnsSettings = DnsSettings(),
    val routingSettings: RoutingSettings = RoutingSettings(),
    val perAppInboundSettings: PerAppInboundSettings = PerAppInboundSettings(),
    val vpnInboundSettings: VpnInboundSettings = VpnInboundSettings(),
    val connection: ConnectionSettings = ConnectionSettings()
)
