package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
        val result = mutableListOf<Node>()
        NodeLocationResolver.classify(nodes, RegionLookupMethod.ENTRY_GEOIP, { host ->
            dns.merge(host, 1, Int::plus)
            when (host) {
                "missing.test" -> throw UnknownHostException()
                "example.org", "alias.test" -> arrayOf(InetAddress.getByName("192.0.2.2"), InetAddress.getByName("2001:db8::1"))
                else -> InetAddress.getAllByName(host)
            }.toList()
        }, GeoIpDatabase.CountryCache { ip ->
            queries.merge(ip, 1, Int::plus)
            if (ip.address.size == 16) "JP" else null
        }::get, LocationDnsCache { 0L }) { result.addAll(it) }
        assertEquals(nodes.map { it.id }.sorted(), result.map { it.id }.sorted())
        assertEquals(5, dns.size)
        assertTrue(dns.values.all { it == 1 })
        assertEquals(2, queries.size)
        assertTrue(queries.values.all { it == 1 })
        assertEquals(80, result.count { it.country == "JP" })
        assertEquals(40, result.count { it.country == Node.UNKNOWN_COUNTRY })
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
            suspend fun countries(): List<String?> {
                val result = mutableListOf<Node>()
                NodeLocationResolver.classify(nodes, RegionLookupMethod.ENTRY_GEOIP, { listOf(InetAddress.getByName(it)) },
                    { GeoIpDatabase.lookup(geo, it) }, LocationDnsCache { 0L }) { result.addAll(it) }
                return result.map { it.country }
            }
            assertEquals(listOf("US", "US"), countries())
            val timestamp = geo.lastModified()
            geo.writeBytes(geo.readBytes().also { it[4] = 74; it[5] = 80 })
            assertTrue(geo.setLastModified(timestamp + 2000))
            assertEquals(listOf("JP", "JP"), countries())
        } finally {
            geo.delete()
        }
    }

    @Test fun nodeNameMethodUsesOnlyTheLastHopWithoutDnsOrGeoIp() = runBlocking {
        val nodes = listOf(
            Node("hk", "香港 IPLC 01", NodeType.VLESS, "8.8.8.8", 443, ""),
            Node("relay", "美国入口 → 日本 东京", NodeType.VLESS, "8.8.8.8", 443, ""),
            Node("unknown", "Tokyo 节点", NodeType.VLESS, "1.1.1.1", 443, ""),
            Node("flag", "🇭🇰 IPLC", NodeType.VLESS, "1.1.1.1", 443, ""),
            Node("code", "100ms US-01", NodeType.VLESS, "1.1.1.1", 443, ""),
        )
        val result = mutableListOf<Node>()
        var dnsCalls = 0
        var geoCalls = 0
        NodeLocationResolver.classify(
            nodes,
            RegionLookupMethod.NODE_NAME,
            resolve = { dnsCalls++; error("节点名模式不应解析入口地址") },
            lookup = { geoCalls++; "GB" },
            cache = LocationDnsCache { 0L },
        ) { result.addAll(it) }
        assertEquals(0, dnsCalls)
        assertEquals(0, geoCalls)
        assertEquals(
            listOf("HK", "JP", Node.UNKNOWN_COUNTRY, "HK", "US"),
            result.sortedBy { nodes.indexOfFirst { node -> node.id == it.id } }.map { it.country },
        )
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun workersRefillAndFlushBeforeTimeout() = runTest {
        val nodes = List(34) { Node("$it", "test", NodeType.VLESS, "$it.test", 443, "") }
        val batches = mutableListOf<Pair<Long, List<Node>>>()
        var active = 0
        var peak = 0
        var cancelled = false
        NodeLocationResolver.classify(nodes, RegionLookupMethod.ENTRY_GEOIP, { host ->
            peak = maxOf(peak, ++active)
            try {
                when (host) {
                    "0.test" -> try { awaitCancellation() } finally { cancelled = true }
                    "1.test" -> delay(10)
                    "32.test", "33.test" -> delay(20)
                    else -> delay(350)
                }
                listOf(InetAddress.getByName("192.0.2.1"))
            } finally {
                active--
            }
        }, { "JP" }, LocationDnsCache { testScheduler.currentTime }) {
            batches.add(testScheduler.currentTime to it)
        }
        assertEquals(32, peak)
        assertEquals(0, active)
        assertTrue(cancelled)
        assertEquals(listOf(200L, 400L, 3000L), batches.map { it.first })
        assertEquals(listOf("1", "32", "33"), batches.first().second.map { it.id })
        assertEquals(Node.UNKNOWN_COUNTRY, batches.last().second.single().country)
        assertEquals(34, batches.sumOf { it.second.size })
    }

    @Test fun onlySuccessfulDnsIsCachedForFiveMinutes() = runTest {
        var time = 0L
        var calls = 0
        val cache = LocationDnsCache { time }
        suspend fun query() = cache.resolve("example.org") {
            if (++calls == 1) emptyList() else listOf(InetAddress.getByName("192.0.2.1"))
        }
        assertTrue(query().isEmpty())
        assertEquals(1, query().size)
        time = 299999
        query()
        assertEquals(2, calls)
        time++
        query()
        assertEquals(3, calls)
    }

    @Test fun parentCancellationStopsLookupWithoutWritingUnknown() = runTest {
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch {
            NodeLocationResolver.classify(listOf(Node("1", "test", NodeType.VLESS, "a.test", 443, "")),
                RegionLookupMethod.ENTRY_GEOIP,
                { started.complete(Unit); awaitCancellation() }, { null }, LocationDnsCache { 0L }) {
                fail("cancelled classification wrote a result")
            }
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
    }
}
