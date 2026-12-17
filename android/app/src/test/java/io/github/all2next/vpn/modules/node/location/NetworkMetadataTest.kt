package io.github.all2next.vpn.modules.node.location

import io.github.all2next.vpn.shared.model.AsnSource
import io.github.all2next.vpn.shared.model.RegionSource
import io.github.all2next.vpn.shared.model.IpLookupSettings
import io.github.all2next.vpn.modules.node.api.NetworkService
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

class NetworkMetadataTest {
    @Test fun remoteFirstStopsAfterSuccessAndFallsThroughOnFailure() = runBlocking {
        var requests = 0
        val resolver = IpMetadataResolver({ "JP" }, { error("unexpected local ASN lookup") }, IpWhoLookup {
            requests++
            if (requests == 1) RemoteNetwork("US", 123L, "Example") else null
        })
        val fields = IpLookupSettings(
            regionOrder = listOf(RegionSource.REMOTE, RegionSource.NAME, RegionSource.LOCAL),
            regionSources = RegionSource.entries.toSet(),
            asnOrder = AsnSource.entries.reversed(), cloudRanges = false
        )
        val first = resolver.lookup("8.8.8.8", null, true, fields) { error("unexpected name lookup") }.last()
        assertEquals("US", first.countryCode)
        assertEquals(123L, first.asn)
        assertEquals(1, requests)
        val fallback = resolver.lookup("1.1.1.1", null, true, fields.copy(asn = false)) { "HK" }.last()
        assertEquals("HK", fallback.countryCode)
        assertEquals(2, requests)
        val original = resolver.lookup("8.8.4.4", null, false, fields.copy(asn = false)).last()
        assertEquals("JP", original.countryCode)
        assertEquals(2, requests)
    }

    @Test fun firstCompleteAsnWins() = runBlocking {
        val resolver = IpMetadataResolver({ "US" }, {
            LocalNetwork(AsRecord(15169, "Google LLC"), null, 1)
        }, IpWhoLookup { RemoteNetwork("US", 8075, "Microsoft") })
        val local = IpLookupSettings()
        val remote = local.copy(asnOrder = AsnSource.entries.reversed())
        assertEquals(15169L, resolver.lookup("8.8.8.8", null, true, local).last().asn)
        assertEquals(8075L, resolver.lookup("8.8.8.8", null, true, remote).last().asn)
    }

    @Test fun regionOrderAndRemotePermissionsAreIndependent() = runBlocking {
        var geoCalls = 0
        var onlineCalls = 0
        val resolver = IpMetadataResolver({ geoCalls++; "US" }, { null }, IpWhoLookup {
            onlineCalls++
            RemoteNetwork("DE", 123L, "Example")
        })
        val fields = IpLookupSettings(regionSources = RegionSource.entries.toSet(), asnRemote = false)
        val ip = "8.8.8.8"
        val named = resolver.lookup(ip, null, true, fields) { "JP" }.last()
        assertEquals("JP", named.countryCode)
        assertEquals("节点字串", named.countrySource)
        assertEquals(0, geoCalls)
        assertEquals("US", resolver.lookup(ip, null, true, fields).last().countryCode)
        val local = fields.copy(regionOrder = listOf(RegionSource.LOCAL, RegionSource.NAME, RegionSource.REMOTE))
        assertEquals("US", resolver.lookup(ip, null, true, local) { error("unexpected name lookup") }.last().countryCode)
        val offline = fields.copy(regionSources = setOf(RegionSource.NAME))
        assertNull(resolver.lookup(ip, null, true, offline).last().countryCode)
        assertEquals(0, onlineCalls)
        val online = resolver.lookup(ip, null, true, offline.copy(regionSources = setOf(RegionSource.REMOTE))).last()
        assertEquals("DE", online.countryCode)
        assertNull(online.asn)
        assertEquals(1, onlineCalls)
    }

    @Test fun localAsnCloudAndCdnCanBeSelectedSeparately() = runBlocking {
        val resolver = IpMetadataResolver({ null }, {
            LocalNetwork(AsRecord(15169L, "Google LLC"), CloudRange.GOOGLE, 1)
        }, IpWhoLookup { null })
        val fields = IpLookupSettings(asnLocal = false, cloudRanges = false, cdnBrand = false)
        suspend fun lookup(options: IpLookupSettings) =
            resolver.lookup("8.8.8.8", "Cloudflare", false, options).last()
        assertNull(lookup(fields).brand)
        assertEquals("Cloudflare", lookup(fields.copy(cdnBrand = true)).brand?.name)
        assertEquals(15169L, lookup(fields.copy(asnLocal = true)).asn)
        assertNotNull(lookup(fields.copy(cloudRanges = true)).cloudSource)
    }

    @Test fun disabledLookupsSkipTheirSourcesAndIgnoreUnrequestedRemoteFields() = runBlocking {
        var geoCalls = 0
        var networkCalls = 0
        var remoteCalls = 0
        val resolver = IpMetadataResolver({ geoCalls++; "US" }, { networkCalls++; null }, IpWhoLookup {
            remoteCalls++
            RemoteNetwork("HK", 123L, "Example")
        })
        val region = resolver.lookup("8.8.8.8", null, true, IpLookupSettings(asn = false)).last()
        assertEquals("US", region.countryCode)
        assertNull(region.asn)
        assertEquals(0, networkCalls)
        assertEquals(0, remoteCalls)
        val provider = resolver.lookup("8.8.8.8", null, true, IpLookupSettings(regionSources = emptySet())).last()
        assertNull(provider.countryCode)
        assertEquals(123L, provider.asn)
        assertEquals(1, geoCalls)
        assertEquals(1, networkCalls)
        assertEquals(1, remoteCalls)
    }

    @Test fun nodeNameTakesPriorityOverLocalGeoIp() = runBlocking {
        val geo = File.createTempFile("test-geoip", ".dat")
        try {
            // 测试用 GeoIP 条目，将保留网段 192.0.2.0/24 标记为 US。
            geo.writeBytes(byteArrayOf(10, 14, 10, 2, 85, 83, 18, 8, 10, 4, -64, 0, 2, 0, 16, 24))
            val node = Node("1", "中国香港", NodeType.VLESS, "192.0.2.1", 443, "")
            val nodes = listOf(node, node.copy(id = "2", name = "节点 62ms"))
            assertEquals(listOf("HK", "US"), NodeLocationResolver.enrichNodes(nodes, geo).map { it.country })
        } finally {
            geo.delete()
        }
    }

    private fun ip(value: String) = checkNotNull(parseNumericAddress(value))

    @Test fun shippedIndexAndFailedUpdate() {
        val dir = createTempDirectory().toFile()
        try {
            assertNull(AsnDatabase.open(dir) { throw IOException() })
            val db = checkNotNull(AsnDatabase.open(dir) { File("src/main/assets/network-asn.gzip").inputStream() })
            assertEquals(13335L, db.lookup(ip("1.1.1.1")).record?.number)
            val v6 = db.lookup(ip("2606:4700:4700::1111"))
            assertEquals(13335L, v6.record?.number)
            assertSame(v6, db.lookup(ip("2606:4700:4700:0:0:0:0:1111")))
            assertNull(db.lookup(ip("192.168.1.1")).record)
            assertEquals(CloudRange.AZURE, db.lookup(ip("4.144.0.1")).cloud)
            assertEquals(CloudRange.GOOGLE, db.lookup(ip("34.1.208.1")).cloud)
            assertNull(db.lookup(ip("8.8.8.8")).cloud)
            val prior = AsnDatabase.open(dir) { byteArrayOf(1, 2, 3).inputStream() }
            assertEquals(15169L, prior?.lookup(ip("2001:4860:4860::8888"))?.record?.number)
            val badChecksum = ByteArrayOutputStream()
            GZIPOutputStream(badChecksum).use { it.write(ByteArray(128)) }
            val recovered = AsnDatabase.open(dir) { badChecksum.toByteArray().inputStream() }
            assertEquals(13335L, recovered?.lookup(ip("1.1.1.1"))?.record?.number)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun unknownOwnerIsPreservedWithoutGuessingBrand() = runBlocking {
        val resolver = IpMetadataResolver({ "US" }, {
            LocalNetwork(AsRecord(64512, "Example Network"), null, 202612)
        }, IpWhoLookup { throw AssertionError("Complete local results must not trigger a request") })
        val result = resolver.lookup("8.8.8.8", null, true).last()
        assertEquals("Example Network", result.organization)
        assertNull(result.brand)
        assertTrue(result.services.isEmpty())
    }

    @Test fun exactOwnerAndRangeEvidence() {
        val expected = mapOf(4134L to "chinatelecom", 4809L to "chinatelecom", 4837L to "unicom",
            9808L to "cmcc", 146788L to "cbn", 7018L to "att", 2914L to "ntt", 16509L to "aws",
            37963L to "aliyun", 45090L to "tencent", 20940L to "akamai", 54113L to "fastly",
            15169L to "google", 8075L to "microsoft")
        for ((asn, id) in expected) {
            assertEquals(id, NetworkBrands.identify(asn, "Cloudflare, Inc.", null, "Fastly")?.first?.id)
        }
        assertEquals("azure", NetworkBrands.identify(8075, null, CloudRange.AZURE, null)?.first?.id)
        assertEquals("gcp", NetworkBrands.identify(15169, null, CloudRange.GOOGLE, null)?.first?.id)
        assertEquals("cloudflare", NetworkBrands.identify(null, " cloudflare, INC. ", null, null)?.first?.id)
        assertNull(NetworkBrands.identify(null, "Not Cloudflare, Inc.", null, null))
        assertEquals("fastly", NetworkBrands.identify(null, null, null, "Fastly")?.first?.id)
    }

    @Test fun localGeoDoesNotSuppressRemoteAsnAndLocalOnlyNeverSends() = runBlocking {
        var calls = 0
        val resolver = IpMetadataResolver({ "HK" }, { throw IOException() }, IpWhoLookup {
            calls++
            RemoteNetwork("US", 13335, "Cloudflare, Inc.")
        })
        assertNull(resolver.lookup("1.1.1.1", null, false).last().asn)
        assertEquals(0, calls)
        val result = resolver.lookup("1.1.1.1", null, true).last()
        assertEquals("HK", result.countryCode)
        assertEquals(13335L, result.asn)
        assertEquals("cloudflare", result.brand?.id)
        assertTrue(result.services.isEmpty())
        val fallback = IpMetadataResolver({ null }, { null }, IpWhoLookup { RemoteNetwork("US", null, null) })
        assertEquals("US", fallback.lookup("1.1.1.1", null, true).last().countryCode)
        assertEquals(1, calls)
    }

    @Test fun independentServicesAndConflictingOrganization() = runBlocking {
        val resolver = IpMetadataResolver({ null }, {
            LocalNetwork(AsRecord(8075, null), CloudRange.AZURE, 202612)
        }, IpWhoLookup { RemoteNetwork("US", 54113, "Fastly, Inc.") })
        val result = resolver.lookup("4.144.0.1", "Fastly", true).last()
        assertNull(result.organization)
        assertEquals("azure", result.brand?.id)
        assertEquals("Fastly", result.cdnProvider)
        assertEquals(setOf(NetworkService.CLOUD_RANGE, NetworkService.CDN), result.services)
    }

    @Test fun strictResponseValidationAndUnsignedAsn() {
        val addr = ip("2606:4700:4700::1111")
        val body = """{"success":true,"ip":"2606:4700:4700::1111","connection":{"asn":4294967295,"org":"Example"}}"""
        assertEquals(4294967295L, IpWhoLookup.parse(addr, body)?.number)
        assertNull(IpWhoLookup.parse(addr, body.replace("4294967295", "4294967296"))?.number)
        assertNull(IpWhoLookup.parse(ip("1.1.1.1"), body))
        assertNull(IpWhoLookup.parse(addr, "{"))
        assertNull(parseNumericAddress("example.com"))
    }

    @Test fun concurrentCacheAndFailureExpiry() = runBlocking {
        var now = 0L
        var calls = 0
        val client = IpWhoLookup({ now }) {
            delay(5)
            if (++calls == 1) throw IOException()
            RemoteNetwork("US", null, null)
        }
        for (addr in listOf("127.0.0.1", "10.1.2.3", "100.64.0.2", "fc00::1", "2001:db8::1")) {
            assertNull(client.get(ip(addr)))
        }
        val addr = ip("2606:4700:4700::1111")
        List(8) { async { client.get(addr) } }.awaitAll().forEach { assertNull(it) }
        assertEquals(1, calls)
        now = TimeUnit.SECONDS.toNanos(31)
        assertEquals("US", client.get(addr)?.country)
        assertEquals("US", client.get(ip("2606:4700:4700:0:0:0:0:1111"))?.country)
        assertEquals(2, calls)
    }
}
