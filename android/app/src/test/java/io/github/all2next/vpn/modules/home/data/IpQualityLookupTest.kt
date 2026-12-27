package io.github.all2next.vpn.modules.home.data

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IpQualityLookupTest {
    private val ip = "8.8.8.8"

    private val residentialLocate = """
        {
          "ip": "$ip",
          "privacy": {
            "is_vpn": false,
            "is_proxy": false,
            "is_tor": false,
            "is_abuser": false,
            "is_hosting": false
          },
          "company": {"name": "Example Broadband", "type": "isp"},
          "asn": {"asn": "AS64500", "name": "Example Network", "type": "isp"}
        }
    """.trimIndent()

    private val residentialQuery = """
        {
          "risk": {
            "is_vpn": false,
            "is_proxy": false,
            "is_tor": false,
            "is_datacenter": false,
            "is_mobile": false
          },
          "isp": {"org": "Example Organization", "asn": 64500}
        }
    """.trimIndent()

    private val hostingProxyQuery = """
        {
          "risk": {
            "is_vpn": false,
            "is_proxy": true,
            "is_tor": false,
            "is_datacenter": true,
            "is_mobile": false
          },
          "isp": {"org": "Example Hosting", "asn": "AS64501"}
        }
    """.trimIndent()

    private val riskyCheck = """
        {
          "status": "ok",
          "$ip": {
            "network": {"type": "Hosting", "organisation": "Example Hosting", "asn": "AS64501"},
            "detections": {
              "vpn": true,
              "proxy": true,
              "tor": true,
              "hosting": true,
              "compromised": true,
              "scraper": false
            }
          }
        }
    """.trimIndent()

    @Test fun parsesAndScoresResidentialIpFromRealSourceShape() = runBlocking {
        val lookup = IpQualityLookup(fetch = { source, _ ->
            when (source) {
                IpQualitySource.IP_LOCATE -> residentialLocate
                IpQualitySource.IP_QUERY -> residentialQuery
                else -> null
            }
        })

        val quality = checkNotNull(lookup.lookup(ip))

        assertEquals(IpAddressType.RESIDENTIAL, quality.type)
        assertEquals(100, quality.score)
        assertEquals(IpQualityLevel.GOOD, quality.level)
        assertEquals("Example Broadband", quality.organization)
        assertEquals(64500L, quality.asn)
    }

    @Test fun hostingAndProxyFlagsProduceNormalQuality() = runBlocking {
        val lookup = IpQualityLookup(fetch = { source, _ ->
            if (source == IpQualitySource.IP_QUERY) hostingProxyQuery else null
        })

        val quality = checkNotNull(lookup.lookup(ip))

        assertEquals(IpAddressType.HOSTING, quality.type)
        assertEquals(55, quality.score)
        assertEquals(IpQualityLevel.NORMAL, quality.level)
        assertEquals("Example Hosting", quality.organization)
    }

    @Test fun abuseAndTorSignalsProduceRiskyQuality() = runBlocking {
        val lookup = IpQualityLookup(fetch = { source, _ ->
            if (source == IpQualitySource.PROXY_CHECK) riskyCheck else null
        })

        val quality = checkNotNull(lookup.lookup(ip))

        assertEquals(IpAddressType.HOSTING, quality.type)
        assertEquals(0, quality.score)
        assertEquals(IpQualityLevel.RISKY, quality.level)
    }

    @Test fun fallsBackToSecondWaveOnlyWhenScoringSourcesHaveNoType() = runBlocking {
        val fallback = """
            {
              "is_vpn": false,
              "is_proxy": false,
              "is_tor": false,
              "is_abuser": false,
              "is_datacenter": true,
              "is_mobile": false,
              "company": {"name": "Fallback Hosting", "type": "hosting"},
              "asn": {"asn": 64502}
            }
        """.trimIndent()
        val calls = mutableListOf<IpQualitySource>()
        val lookup = IpQualityLookup(fetch = { source, _ ->
            calls += source
            if (source == IpQualitySource.IP_API_IS) fallback else null
        })

        val quality = checkNotNull(lookup.lookup(ip))

        assertEquals(IpAddressType.HOSTING, quality.type)
        assertEquals("Fallback Hosting", quality.organization)
        assertEquals(64502L, quality.asn)
        assertEquals(
            listOf(
                IpQualitySource.IP_LOCATE,
                IpQualitySource.IP_QUERY,
                IpQualitySource.PROXY_CHECK,
                IpQualitySource.IDENT_ME,
                IpQualitySource.IP_API_IS,
            ),
            calls,
        )
    }

    @Test fun rejectsMismatchedIdentMeAndInvalidAddresses() = runBlocking {
        val lookup = IpQualityLookup(fetch = { source, _ ->
            when (source) {
                IpQualitySource.IDENT_ME ->
                    """{"ip":"1.1.1.1","type":"isp","aso":"Wrong Address","asn":13335}"""
                else -> null
            }
        })

        assertNull(lookup.lookup(ip))
        assertNull(lookup.lookup("example.com"))
    }

    @Test fun cachesSuccessfulAndFailedLookupsForTheirOwnWindows() = runBlocking {
        var now = 0L
        var calls = 0
        var succeed = false
        val lookup = IpQualityLookup({ now }, { source, _ ->
            calls++
            if (succeed && source == IpQualitySource.IP_LOCATE) residentialLocate else null
        })

        assertNull(lookup.lookup(ip))
        val failures = calls
        now = TimeUnit.MINUTES.toNanos(5) + 1
        succeed = true
        checkNotNull(lookup.lookup(ip))
        val successes = calls

        now += TimeUnit.DAYS.toNanos(2)
        checkNotNull(lookup.lookup(ip))
        assertEquals(successes, calls)

        now += TimeUnit.DAYS.toNanos(1) + 1
        checkNotNull(lookup.lookup(ip))
        assertEquals(successes + 3, calls)
        assertEquals(5, failures)
    }
}
