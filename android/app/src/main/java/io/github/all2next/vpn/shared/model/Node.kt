package io.github.all2next.vpn.shared.model

import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.shared.util.CountryCodeResolver

/** Business identity and measurements. Protocol configuration is read through spec. */
data class Node(
    val id: String,                       // 唯一标识 (MD5 of rawLink)
    val name: String,                     // 节点名称
    val type: NodeType,                   // 协议类型
    val server: String,                   // 服务器地址
    val port: Int,                        // 端口
    val rawLink: String,                  // 原始链接
    val country: String? = null,          // 国家代码 (如 "JP", "US")
    val countryName: String? = null,      // 国家名称 (如 "日本", "美国")
    val latency: Int = -1,                // 延迟(ms), -1表示未测试
    val tcpingLatency: Int = -1,          // TCPing延迟(ms), -1表示未测试
    val urlTestLatency: Int = -1,         // 204 URLTest延迟(ms), -1表示未测试
    val subscriptionSourceId: String? = null,
    val subscriptionSourceName: String? = null,
    val subscriptionUpdatedAt: Long = 0L, // 仓库源最近更新时间戳
    val isAvailable: Boolean = true,      // 是否可用
    val lastTestedAt: Long = 0,           // 上次测试时间戳
    val sortOrder: Int = 0,               // 排序顺序
    val downloadMbps: Float = 0f,         // 下载带宽(Mbps)
    val uploadMbps: Float = 0f,           // 上传带宽(Mbps)
    val autoTestStatus: String = "",      // 自动化测试状态
    val autoTestedAt: Long = 0,           // 自动化测试时间戳
    val source: NodeSource = NodeSource.SUBSCRIPTION,
    val nodeSpecJson: String? = null
) {
    internal fun supportsTcping(): Boolean = runCatching {
        when (val options = spec.protocol) {
            is ProtocolOptions.Naive -> options.quic != true
            is ProtocolOptions.Shadowsocks -> options.network != "udp" && options.pluginOptions?.contains("mode=quic") != true
            else -> type in setOf(NodeType.VLESS, NodeType.VMESS, NodeType.TROJAN,
                NodeType.ANYTLS, NodeType.SOCKS, NodeType.HTTP) &&
                spec.transport?.network !in setOf(Network.KCP, Network.QUIC)
        }
    }.getOrDefault(false)

    companion object {
        const val UNKNOWN_COUNTRY = "ZZ"
    }

    // Room stores the schema inside the encrypted JSON column. Only legacy rows lack it.
    @delegate:Transient
    internal val spec: NodeSpec by lazy {
        val decoded = nodeSpecJson?.let(NodeSpecCodec::decode) ?: ProtocolInput.uri(rawLink).normalize()
        require(decoded.type == type) { "INVALID_PARAMETER: protocol" }
        decoded
    }

    override fun toString() = "Node(type=$type)"

    /**
     * 读取原始节点链接。
     */
    fun getRawLinkPlain(): String = rawLink

    /** 获取按地区组查询规则写入的地区代码。 */
    fun getCountryCode(): String? = if (country == UNKNOWN_COUNTRY) country else CountryCodeResolver.normalizeCountryCode(country)

    /** 未知地区显示通用标记。 */
    fun getRegionMarker(): String {
        val code = getCountryCode()?.takeUnless { it == UNKNOWN_COUNTRY }
            ?: return "🌐"
        return if (code == "TW") "TW" else CountryCodeResolver.flagEmoji(code) ?: "🌐"
    }
    
    /**
     * 获取显示名称（去除国旗emoji）
     */
    fun getDisplayName(): String {
        val result = StringBuilder()
        var i = 0
        while (i < name.length) {
            val codePoint = name.codePointAt(i)
            val charCount = Character.charCount(codePoint)
            
            // 检查当前代码点是否为区域指示符（U+1F1E6 至 U+1F1FF）
            if (codePoint in 0x1F1E6..0x1F1FF) {
                // 跳过当前字符，如果下一个字符也是，则一并跳过。
                if (i + charCount < name.length) {
                    val nextCodePoint = name.codePointAt(i + charCount)
                    if (nextCodePoint in 0x1F1E6..0x1F1FF) {
                        i += charCount + Character.charCount(nextCodePoint)
                        continue
                    }
                }
                i += charCount
                continue
            }

            result.append(String(Character.toChars(codePoint)))
            i += charCount
        }
        return result.toString().trim()
    }

    /** 获取连接信息中展示的订阅组名称。 */
    fun getConnectionGroupName(): String =
        subscriptionSourceName?.trim()?.takeIf(String::isNotEmpty)
            ?: subscriptionSourceId?.trim()?.takeIf(String::isNotEmpty)
            ?: "未分组订阅"
    
    /**
     * 获取延迟显示文本
     */
    fun getLatencyText(): String {
        return when {
            latency == -1 -> "未测试"
            latency == -2 -> "超时"
            !isAvailable -> "不可用"
            else -> "${latency}ms"
        }
    }
    
    /**
     * 获取延迟等级 (用于颜色显示)
     */
    fun getLatencyLevel(): LatencyLevel {
        return when {
            latency < 0 || !isAvailable -> LatencyLevel.BAD
            latency <= 200 -> LatencyLevel.GOOD
            latency <= 400 -> LatencyLevel.MEDIUM
            else -> LatencyLevel.BAD
        }
    }
}

enum class LatencyLevel {
    GOOD, MEDIUM, BAD
}

enum class NodeSource {
    SUBSCRIPTION,
    /** 用户创建的本地订阅组节点。 */
    LOCAL_GROUP
}

/** A distinct subscription source currently available in the local node database. */
data class SubscriptionGroup(
    val sourceId: String,
    val name: String,
    val updatedAt: Long = 0L
)
