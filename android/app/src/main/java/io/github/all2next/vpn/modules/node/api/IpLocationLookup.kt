package io.github.all2next.vpn.modules.node.api

/** 根据用户配置的节点地区查询规则解析检测到的公网 IP。 */
internal interface IpLocationLookup {
    suspend fun countryCodeForIp(ipAddress: String): String?
}
