package io.github.all2next.vpn.modules.node.api

/** 可排序的地区组查询方式；按卡片顺序执行，首个命中结果会停止后续查询。 */
enum class RegionLookupMethod(
    val title: String,
    val description: String
) {
    NODE_NAME(
        "节点名称匹配地区",
        "从节点名称中的地区名称、国家代码或国旗识别地区。"
    ),
    LOCAL_GEOIP(
        "本地 GeoIP 数据库",
        "解析节点服务器地址后，使用本机 geoip.dat 查询归属地区。"
    ),
    REMOTE_API(
        "远程 API",
        "通过 ipwho.is 查询节点地区。首页也可用它补充入口、出口公网 IP 的地区和网络归属，原始 IP 仅在本地查询。"
    );

    companion object {
        /** 默认按节点名称、本地 GeoIP、远程 API 的顺序查询。 */
        val defaultRules = listOf(NODE_NAME, LOCAL_GEOIP, REMOTE_API)
    }
}
