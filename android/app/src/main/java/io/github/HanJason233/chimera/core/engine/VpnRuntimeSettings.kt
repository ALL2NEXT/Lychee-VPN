package io.github.HanJason233.chimera.core.engine

import androidx.datastore.preferences.core.*
import io.github.HanJason233.chimera.shared.model.ProxyMode
import io.github.HanJason233.chimera.shared.model.DnsSettings
import io.github.HanJason233.chimera.shared.model.IPv6RoutingMode
import io.github.HanJason233.chimera.shared.model.IpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.LanInboundSettings
import io.github.HanJason233.chimera.shared.model.PerAppInboundSettings
import io.github.HanJason233.chimera.shared.model.ProtocolCoreSettings
import io.github.HanJason233.chimera.shared.model.SmartRoutingSettings
import io.github.HanJason233.chimera.shared.model.VpnInboundSettings
import io.github.HanJason233.chimera.shared.model.toIpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.toLegacyIPv6RoutingMode

data class VpnRuntimeSettings(
    val proxyMode: ProxyMode,
    val ipFamilySettings: IpFamilyRoutingSettings,
    val hysteriaUpMbps: Int,
    val hysteriaDownMbps: Int,
    val protocolCoreSettings: ProtocolCoreSettings,
    val lanInbound: LanInboundSettings = LanInboundSettings(),
    val dnsSettings: DnsSettings = DnsSettings(),
    val smartRoutingSettings: SmartRoutingSettings = SmartRoutingSettings(),
    val perAppInboundSettings: PerAppInboundSettings = PerAppInboundSettings(),
    val vpnInboundSettings: VpnInboundSettings = VpnInboundSettings()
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
        protocolCoreSettings: ProtocolCoreSettings,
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
        protocolCoreSettings,
        lanInbound,
        dnsSettings,
        smartRoutingSettings,
        perAppInboundSettings,
        vpnInboundSettings
    )
}
