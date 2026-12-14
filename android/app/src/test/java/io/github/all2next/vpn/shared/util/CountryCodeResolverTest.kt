package io.github.all2next.vpn.shared.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountryCodeResolverTest {
    @Test fun resolvesExitDespiteLatencyOnBothSides() {
        assertEquals("HK", CountryCodeResolver.fromNodeName("未知入口 62ms → 中国香港 | 60ms #5"))
        assertEquals("IT", CountryCodeResolver.fromNodeName("未知入口 334ms → 意大利 | 424ms #60"))
        assertEquals("HK", CountryCodeResolver.fromNodeName("中国香港 60ms #5"))
        assertEquals("HK", CountryCodeResolver.fromFlagEmoji("广州 20ms → 🇭🇰"))
    }

    @Test fun ignoresMeasurementsBeforeCountryNamesAndCodes() {
        val units = listOf("ms", "s", "bps", "kbps", "Mbps", "Gbps", "KB", "mb", "GB", "TB", "Hz", "GHz")
        for (unit in units) {
            assertNull(unit, CountryCodeResolver.fromNodeName("100$unit"))
            assertEquals(unit, "JP", CountryCodeResolver.fromNodeName("100$unit jp"))
        }
        assertEquals("IT", CountryCodeResolver.fromNodeName("62.5MS 100Mbps 意大利"))
    }

    @Test fun onlyLastHopCanSupplyANameOrFlag() {
        for (arrow in listOf("→", "->", "=>")) {
            val prefix = "🇺🇸美国 -> 🇯🇵日本 $arrow"
            assertEquals("HK", CountryCodeResolver.fromNodeName("${prefix}中国香港"))
            assertEquals("HK", CountryCodeResolver.fromFlagEmoji("${prefix}🇭🇰"))
            assertNull(CountryCodeResolver.fromNodeName("$prefix 62ms"))
            assertNull(CountryCodeResolver.fromFlagEmoji("${prefix}意大利"))
            assertNull(CountryCodeResolver.fromNodeName("$prefix  "))
            assertNull(CountryCodeResolver.fromFlagEmoji("$prefix  "))
        }
    }

    @Test fun preservesStandaloneCodesAndEarliestLongestMatch() {
        assertEquals("MS", CountryCodeResolver.fromNodeName("ms 中国香港"))
        assertEquals("GB", CountryCodeResolver.fromNodeName("gB 日本"))
        assertEquals("HK", CountryCodeResolver.fromNodeName("中国香港 us"))
    }
}
