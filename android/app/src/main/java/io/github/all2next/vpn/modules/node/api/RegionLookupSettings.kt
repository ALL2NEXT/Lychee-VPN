package io.github.all2next.vpn.modules.node.api

import kotlinx.coroutines.flow.StateFlow

/** 地区组识别方式。 */
internal enum class RegionLookupMethod(
    val title: String,
    val description: String,
) {
    NODE_NAME(
        "节点名匹配",
        "从节点名称中的国家名称、国家代码或国旗识别，无法识别时归入未知地区。",
    ),
    ENTRY_GEOIP(
        "节点入口 GeoIP",
        "解析节点入口服务器地址并查询本地 geoip.dat，无法识别时归入未知地区。",
    );

    companion object {
        val DEFAULT = ENTRY_GEOIP
    }
}

internal interface RegionLookupSettings {
    val method: StateFlow<RegionLookupMethod>
    fun setMethod(method: RegionLookupMethod)
}
