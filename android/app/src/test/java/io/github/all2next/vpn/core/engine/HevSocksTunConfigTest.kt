package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.SocksCredentials
import io.github.all2next.vpn.core.platform.configuration.AppConfig

import org.junit.Assert.*
import org.junit.Test
import io.github.all2next.vpn.core.engine.tun.HevSocksTunConfig

class HevSocksTunConfigTest {
    @Test fun tunnelAlwaysCarriesBothAddressFamiliesAndDns() {
        val spec = HevSocksTunConfig.tunnel()
        assertEquals(
            listOf("172.19.0.1/30", "fdfe:dcba:9876::1/126"),
            spec.addresses.map { it.cidr }
        )
        assertEquals(listOf("0.0.0.0/0", "::/0"), spec.routes.map { it.cidr })
        assertEquals(
            listOf(AppConfig.VPN_DNS_PRIMARY, AppConfig.VPN_DNS_PRIMARY_IPV6),
            spec.dnsServers
        )

        val endpoint = LocalSocksEndpoint("127.0.0.1", 20800, SocksCredentials("vpn", "secret"))
        val yaml = HevSocksTunConfig.render(endpoint)
        assertTrue(yaml.contains("address: 127.0.0.1"))
        assertTrue(yaml.contains("username: 'vpn'"))
        assertTrue(yaml.contains("password: 'secret'"))
        assertFalse(yaml.contains("mapdns:"))
    }
}
