package io.github.all2next.vpn.modules.home.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitAttributesTest {
    @Test fun allFourAttributesRemainSeparate() {
        val attributes = exitAttributes(mapOf(
            "标签" to "原生 IP（us） · 数据中心", "使用场景" to "数据中心",
            "IP评分" to "100/100", "企业" to "示例企业", "代理检测" to "是"
        ))
        assertEquals(ExitAttributes("数据中心", "原生 IP（us）", "是代理", 100), attributes)
    }

    @Test fun unavailableProxyDoesNotCreateAnAttribute() {
        for (value in listOf("检测失败", "检测超时", "检测中", "n/a", "null", " -- ")) {
            assertNull(exitAttributes(mapOf("代理检测" to value)).proxy)
        }
    }

    @Test fun repeatedLabelsAndSceneYieldOneTypeAndOrigin() {
        val fields = mapOf("标签" to "IPv4 · 家宽IP · 原生 IP · 家宽IP", "使用场景" to "住宅",
            "代理检测" to "未发现代理", "IP评分" to "72/100")
        assertEquals(ExitAttributes("家宽IP", "原生 IP", "未发现代理", 72), exitAttributes(fields))
    }

    @Test fun separateAddressesDoNotShareAttributes() {
        val first = exitAttributes(mapOf("标签" to "广播IP", "使用场景" to "数据中心", "IP评分" to "0/100"))
        val second = exitAttributes(mapOf("代理检测" to "否", "标签" to "非原生IP"))
        assertEquals(ExitAttributes("数据中心", "广播IP", null, 0), first)
        assertEquals(ExitAttributes(null, "非原生IP", "非代理", null), second)
    }

    @Test fun missingOrInvalidValuesAreNotInferred() {
        assertEquals(ExitAttributes(null, null, null, null),
            exitAttributes(mapOf("代理检测" to "未检测", "标签" to "IPv6", "ASN" to "AS123")))
        for (value in listOf("", "-", "101/100", "12/50")) {
            assertNull(exitAttributes(mapOf("IP评分" to value)).score)
        }
    }

    @Test fun nativeTitleKeepsCountryAndOnlyShowsTypeAndProxyBelow() {
        val attributes = exitAttributes(mapOf(
            "标签" to "家宽IP · 原生IP (US) · 原生IP (US)",
            "代理检测" to "已开启代理/VPN"
        ))
        assertEquals("原生IP (US)", attributes.title("US"))
        assertEquals(listOf("家宽IP", "代理/VPN"), attributes.tags)
    }

    @Test fun completeBroadcastLabelTakesPriorityOverShortLabel() {
        val attributes = exitAttributes(mapOf("标签" to "广播IP", "使用场景" to "广播IP (HK)"))
        assertEquals("广播IP (HK)", attributes.title("US"))
        assertEquals(emptyList<String>(), attributes.tags)
        assertEquals("原生 IP（JP）", exitAttributes(mapOf("标签" to "原生 IP（JP）")).title(null))
    }

    @Test fun missingOriginFallsBackToCountryWithoutChangingOtherProxyResults() {
        val attributes = exitAttributes(mapOf("标签" to "IPv6 · 住宅", "代理检测" to "未开启代理/VPN"))
        assertEquals("HK", attributes.title("HK"))
        assertEquals("未知", attributes.title(null))
        assertEquals(listOf("住宅", "未开启代理/VPN"), attributes.tags)
    }
}
