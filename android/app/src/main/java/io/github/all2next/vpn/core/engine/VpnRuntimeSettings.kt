package io.github.all2next.vpn.core.engine

import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.IPv6RoutingMode
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.PerAppInboundSettings
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import io.github.all2next.vpn.shared.model.toIpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.toLegacyIPv6RoutingMode

data class VpnRuntimeSettings(
    val proxyMode: ProxyMode,
    val ipFamilySettings: IpFamilyRoutingSettings,
    val hysteriaUpMbps: Int,
    val hysteriaDownMbps: Int,
    val lanInbound: LanInboundSettings = LanInboundSettings(),
    val dnsSettings: DnsSettings = DnsSettings(),
    val smartRoutingSettings: SmartRoutingSettings = SmartRoutingSettings(),
    val perAppInboundSettings: PerAppInboundSettings = PerAppInboundSettings(),
    val vpnInboundSettings: VpnInboundSettings = VpnInboundSettings(),
    val policy: io.github.all2next.vpn.shared.model.PolicySettings = io.github.all2next.vpn.shared.model.PolicySettings()
) {
    @Deprecated("Use ipFamilySettings")
    val ipv6RoutingMode: IPv6RoutingMode
        get() = ipFamilySettings.toLegacyIPv6RoutingMode()

    @Deprecated("Use the IpFamilyRoutingSettings constructor")
    constructor(
        proxyMode: ProxyMode,
        ipv6RoutingMode: IPv6RoutingMode,
        hysteriaUpMbps: Int,
        hysteriaDownMbps: Int,
        lanInbound: LanInboundSettings = LanInboundSettings(),
        dnsSettings: DnsSettings = DnsSettings(),
        smartRoutingSettings: SmartRoutingSettings = SmartRoutingSettings(),
        perAppInboundSettings: PerAppInboundSettings = PerAppInboundSettings(),
        vpnInboundSettings: VpnInboundSettings = VpnInboundSettings()
    ) : this(
        proxyMode,
        ipv6RoutingMode.toIpFamilyRoutingSettings(),
        hysteriaUpMbps,
        hysteriaDownMbps,
        lanInbound,
        dnsSettings,
        smartRoutingSettings,
        perAppInboundSettings,
        vpnInboundSettings
    )
}
