package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.modules.node.api.CountryGroupingStrategy
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NodeLocationResolverTest {
    @Test fun batchDeduplicatesHostsAndAddressesAndRetainsMisses() = runBlocking {
        val dns = ConcurrentHashMap<String, Int>()
        val queries = ConcurrentHashMap<InetAddress, Int>()
        val hosts = listOf("EXAMPLE.org", "example.org", "alias.test", "[2001:db8::1]", "192.0.2.2", "missing.test")
        val nodes = List(120) {
            Node(it.toString(), "🇭🇰 HK", NodeType.VLESS, hosts[it % hosts.size], 443, "", country = "HK")
        }
        val result = NodeLocationResolver.classify(nodes, { host ->
            dns.merge(host, 1, Int::plus)
            when (host) {
                "missing.test" -> throw UnknownHostException()
                "example.org", "alias.test" -> arrayOf(InetAddress.getByName("192.0.2.2"), InetAddress.getByName("2001:db8::1"))
                else -> InetAddress.getAllByName(host)
            }
        }) { ip ->
            queries.merge(ip, 1, Int::plus)
            if (ip.address.size == 16) "JP" else null
        }
        assertEquals(nodes.map { it.id }, result.map { it.id })
        assertEquals(5, dns.size)
        assertTrue(dns.values.all { it == 1 })
        assertEquals(2, queries.size)
        assertTrue(queries.values.all { it == 1 })
        assertEquals(80, result.count { it.country == "JP" })
        assertEquals(40, CountryGroupingStrategy.groups(result).single { it.name == "未知地区" }.nodeCount)
        assertTrue(result.none { it.country == "HK" })
    }

    @Test fun nodeNamesAndFlagsDoNotOverrideGeoIp() = runBlocking {
        val geo = File.createTempFile("test-geoip", ".dat")
        try {
            // 测试用 GeoIP 条目，将保留网段 192.0.2.0/24 标记为 US。
            geo.writeBytes(byteArrayOf(10, 14, 10, 2, 85, 83, 18, 8, 10, 4, -64, 0, 2, 0, 16, 24))
            val node = Node("1", "中国香港", NodeType.VLESS, "192.0.2.1", 443, "")
            assertEquals("🌐", node.getRegionMarker())
            val nodes = listOf(node, node.copy(id = "2", name = "🇯🇵 JP 62ms"))
            assertEquals(listOf("US", "US"), NodeLocationResolver.enrichNodes(nodes, geo).map { it.country })
        } finally {
            geo.delete()
        }
    }
}
