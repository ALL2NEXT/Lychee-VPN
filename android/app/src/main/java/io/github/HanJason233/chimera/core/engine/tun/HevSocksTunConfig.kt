package io.github.HanJason233.chimera.core.engine.tun

import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.core.network.socks.LocalSocksEndpoint
import io.github.HanJason233.chimera.shared.model.IpFamilyRoutingSettings
import io.github.HanJason233.chimera.shared.model.IPv6RoutingMode
import io.github.HanJason233.chimera.shared.model.toIpFamilyRoutingSettings
import io.github.HanJason233.chimera.core.platform.vpn.TunnelSpec
import io.github.HanJason233.chimera.core.platform.vpn.vpnTunnelSpec

/** HEV 的外部 TUN 配置；后端核心只需提供 SOCKS5 入站。 */
internal object HevSocksTunConfig {
    fun tunnel(settings: IpFamilyRoutingSettings): TunnelSpec = vpnTunnelSpec(settings)

    @Deprecated("Use IpFamilyRoutingSettings")
    fun tunnel(mode: IPv6RoutingMode): TunnelSpec = tunnel(mode.toIpFamilyRoutingSettings())

    fun render(endpoint: LocalSocksEndpoint): String = buildString {
        appendLine("tunnel:")
        appendLine("  name: chimera-hev")
        appendLine("  mtu: ${AppConfig.VPN_MTU}")
        appendLine("  multi-queue: false")
        appendLine("  icmp: 'off'")
        appendLine("socks5:")
        appendLine("  address: ${endpoint.address}")
        appendLine("  port: ${endpoint.port}")
        endpoint.credentials?.let { credentials ->
            appendLine("  username: '${yamlString(credentials.username)}'")
            appendLine("  password: '${yamlString(credentials.password)}'")
        }
        appendLine("  udp: 'udp'")
        appendLine("  pipeline: false")
        appendLine("misc:")
        appendLine("  max-session-count: 1200")
        appendLine("  log-level: error")
    }

    private fun yamlString(value: String): String = value.replace("'", "''")
}
