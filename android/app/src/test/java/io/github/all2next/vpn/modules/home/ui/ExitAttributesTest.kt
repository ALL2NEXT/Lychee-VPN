package io.github.all2next.vpn.modules.home.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitAttributesTest {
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
}
