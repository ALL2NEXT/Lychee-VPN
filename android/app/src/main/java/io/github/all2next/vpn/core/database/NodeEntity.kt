package io.github.all2next.vpn.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType

@Entity(tableName = "nodes")
internal data class NodeEntity(
    @PrimaryKey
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
)

internal fun Node.toEntity() = NodeEntity(
    id = id,
    name = name,
    type = type,
    server = server,
    port = port,
    rawLink = rawLink,
    country = country,
    countryName = countryName,
    latency = latency,
    tcpingLatency = tcpingLatency,
    urlTestLatency = urlTestLatency,
    subscriptionSourceId = subscriptionSourceId,
    subscriptionSourceName = subscriptionSourceName,
    subscriptionUpdatedAt = subscriptionUpdatedAt,
    isAvailable = isAvailable,
    lastTestedAt = lastTestedAt,
    sortOrder = sortOrder,
    downloadMbps = downloadMbps,
    uploadMbps = uploadMbps,
    autoTestStatus = autoTestStatus,
    autoTestedAt = autoTestedAt,
    nodeSpecJson = nodeSpecJson ?: runCatching { io.github.all2next.vpn.shared.model.protocol.NodeSpecCodec.encode(spec) }.getOrNull(),
    source = source
)

internal class NodeTypeConverter {
    @TypeConverter
    fun fromNodeType(type: NodeType): String = type.protocol

    @TypeConverter
    fun toNodeType(protocol: String): NodeType =
        NodeType.entries.find { it.protocol == protocol } ?: NodeType.UNKNOWN

    @TypeConverter
    fun fromNodeSource(source: NodeSource): String = source.name

    @TypeConverter
    fun toNodeSource(source: String): NodeSource =
        runCatching { NodeSource.valueOf(source) }.getOrDefault(NodeSource.SUBSCRIPTION)
}
