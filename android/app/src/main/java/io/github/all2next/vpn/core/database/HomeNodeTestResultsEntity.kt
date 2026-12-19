package io.github.all2next.vpn.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo

/**
 * 按节点保存首页测试结果，避免订阅刷新替换节点记录或应用进程回收时丢失。
 * 保留旧版结果列以维持 Room 表结构，解锁结果使用 JSON 保存。
 */
@Entity(tableName = "home_node_test_results")
data class HomeNodeTestResultsEntity(
    @PrimaryKey val nodeId: String,
    val tcpingLatency: Int = -1,
    val urlTestLatency: Int = -1,
    val downloadMbps: Float = 0f,
    val linkTypeResultJson: String = "",
    val unlockTestResultJson: String = "",
    /** 记录该节点最近一次测试类型，供节点卡片独立选择展示结果。 */
    @ColumnInfo(defaultValue = "NULL") val lastTestStage: String? = null,
    val updatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "NULL") val packetLossPercent: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val linkLossPercent: Float? = null,
    @ColumnInfo(defaultValue = "NULL") val jitterMs: Int? = null,
    @ColumnInfo(defaultValue = "0") val bandwidthLowerBound: Boolean = false
)
