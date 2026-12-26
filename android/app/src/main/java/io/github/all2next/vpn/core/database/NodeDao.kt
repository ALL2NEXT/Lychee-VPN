package io.github.all2next.vpn.core.database

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.core.database.NodeGroupEntity
import io.github.all2next.vpn.core.database.NodeGroupMemberEntity
import io.github.all2next.vpn.shared.model.SubscriptionGroup
import io.github.all2next.vpn.shared.model.ManualGroupTestStage

data class NodeLatencyUpdate(
    val nodeId: String,
    val latency: Int,
    val isAvailable: Boolean,
)

data class NodeLocationUpdate(
    val nodeId: String,
    val server: String,
    val country: String?,
    val countryName: String?
)

data class NodeGroupWithNodeCount(
    @Embedded val group: NodeGroupEntity,
    @ColumnInfo(name = "nodeCount") val nodeCount: Int
)

@Dao
internal interface NodeDao {
    @Query("SELECT * FROM nodes ORDER BY sortOrder ASC, id ASC")
    fun getAllNodes(): Flow<List<Node>>

    @Query("SELECT * FROM nodes WHERE source = 'SUBSCRIPTION' ORDER BY sortOrder ASC, id ASC")
    fun getSubscriptionNodes(): Flow<List<Node>>

    @Query("SELECT * FROM nodes WHERE source = 'SUBSCRIPTION' AND subscriptionSourceId = :sourceId ORDER BY sortOrder ASC, id ASC")
    fun getSubscriptionNodesBySource(sourceId: String): Flow<List<Node>>

    @Query("SELECT subscriptionSourceId AS sourceId, COALESCE(MAX(subscriptionSourceName), subscriptionSourceId) AS name, COALESCE(MAX(subscriptionUpdatedAt), 0) AS updatedAt FROM nodes WHERE source = 'SUBSCRIPTION' AND subscriptionSourceId IS NOT NULL GROUP BY subscriptionSourceId ORDER BY CAST(subscriptionSourceId AS INTEGER) ASC, name ASC")
    fun getSubscriptionGroups(): Flow<List<SubscriptionGroup>>

    /** 私人源摘要；地区组由应用按地区规则动态汇总。 */
    @Query("SELECT * FROM node_groups WHERE type IN ('IMPORTED', 'SUBSCRIPTION') ORDER BY sortOrder ASC, createdAt ASC")
    fun getUserSubscriptionGroups(): Flow<List<NodeGroupEntity>>

    @Query(
        """
        SELECT g.*, COUNT(m.nodeId) AS nodeCount
        FROM node_groups AS g
        LEFT JOIN node_group_members AS m ON g.id = m.groupId
        WHERE g.type IN ('IMPORTED', 'SUBSCRIPTION')
        GROUP BY g.id
        ORDER BY g.sortOrder ASC, g.createdAt ASC
        """
    )
    fun getUserSubscriptionGroupsWithCount(): Flow<List<NodeGroupWithNodeCount>>

    @Query("UPDATE node_groups SET sortOrder = :position WHERE id = :id")
    suspend fun setGroupPosition(id: String, position: Int)

    @Query("SELECT id FROM node_groups WHERE type IN ('IMPORTED', 'SUBSCRIPTION') ORDER BY sortOrder, createdAt")
    suspend fun orderedPersonalIds(): List<String>

    @Transaction
    suspend fun moveGroup(id: String, up: Boolean) {
        val ids = orderedPersonalIds().toMutableList()
        val index = ids.indexOf(id)
        val target = index + if (up) -1 else 1
        if (index < 0 || target !in ids.indices) return
        ids.add(target, ids.removeAt(index))
        // 新组默认位置为 0，排在已排序分组之后。
        ids.forEachIndexed { i, key -> setGroupPosition(key, i - ids.size) }
    }

    @Query("SELECT n.* FROM nodes AS n INNER JOIN node_group_members AS m ON n.id = m.nodeId WHERE m.groupId = :groupId ORDER BY m.sortOrder ASC, n.sortOrder ASC, n.id ASC")
    fun getNodesByGroup(groupId: String): Flow<List<Node>>

    @Query("SELECT DISTINCT n.* FROM nodes AS n INNER JOIN node_group_members AS m ON n.id = m.nodeId WHERE m.groupId IN (:groupIds) ORDER BY n.sortOrder ASC, n.id ASC")
    fun getNodesByGroups(groupIds: List<String>): Flow<List<Node>>
    
    @Query("SELECT * FROM nodes WHERE id = :id")
    suspend fun getNodeById(id: String): Node?

    @Query("SELECT * FROM node_groups WHERE id = :groupId LIMIT 1")
    suspend fun getNodeGroupById(groupId: String): NodeGroupEntity?

    @Query("SELECT * FROM nodes WHERE id = :id")
    fun observeNodeById(id: String): Flow<Node?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeEntity(node: NodeEntity)
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeEntities(nodes: List<NodeEntity>)

    // REPLACE 会触发外键级联删除，编辑时只更新已有行。
    @Update
    suspend fun updateGroupNode(node: NodeEntity): Int

    suspend fun insertNode(node: Node) = insertNodeEntity(node.toEntity())

    suspend fun insertNodes(nodes: List<Node>) = insertNodeEntities(nodes.map(Node::toEntity))

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeGroup(group: NodeGroupEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeGroupMembers(members: List<NodeGroupMemberEntity>)

    @Transaction
    suspend fun insertNodeGroupWithNodes(
        group: NodeGroupEntity,
        nodes: List<Node>,
        members: List<NodeGroupMemberEntity>
    ) {
        insertNodeGroup(group)
        if (nodes.isNotEmpty()) insertNodes(nodes)
        if (members.isNotEmpty()) insertNodeGroupMembers(members)
    }

    @Transaction
    suspend fun appendNodesToGroup(
        nodes: List<Node>,
        members: List<NodeGroupMemberEntity>
    ) {
        if (nodes.isNotEmpty()) insertNodes(nodes)
        if (members.isNotEmpty()) insertNodeGroupMembers(members)
    }

    @Query("DELETE FROM node_group_members WHERE groupId = :groupId")
    suspend fun deleteNodeGroupMembers(groupId: String)

    @Query("DELETE FROM node_groups WHERE id = :groupId")
    suspend fun deleteNodeGroup(groupId: String)

    @Query("DELETE FROM node_group_members WHERE groupId = :groupId AND nodeId = :nodeId")
    suspend fun deleteNodeGroupMember(groupId: String, nodeId: String): Int

    @Query("DELETE FROM nodes WHERE source = 'LOCAL_GROUP' AND subscriptionSourceId = :groupId")
    suspend fun deleteLocalGroupNodes(groupId: String)

    @Query(
        """
        UPDATE node_groups SET
            iconMode = :iconMode,
            customIconUrl = :customIconUrl,
            localIconFile = :localIconFile
        WHERE id = :groupId
        """
    )
    suspend fun updateNodeGroupIcon(
        groupId: String,
        iconMode: String,
        customIconUrl: String?,
        localIconFile: String?
    ): Int

    @Query(
        """
        UPDATE node_groups SET
            name = :name,
            subscriptionUrl = :subscriptionUrl,
            userAgentMode = :userAgentMode,
            customUserAgent = :customUserAgent,
            subscriptionUploadBytes = :subscriptionUploadBytes,
            subscriptionDownloadBytes = :subscriptionDownloadBytes,
            subscriptionTotalBytes = :subscriptionTotalBytes,
            subscriptionExpireAt = :subscriptionExpireAt,
            subscriptionUpdatedAt = :subscriptionUpdatedAt
        WHERE id = :groupId
        """
    )
    suspend fun updateNodeGroupWithSubscriptionInfo(
        groupId: String,
        name: String,
        subscriptionUrl: String?,
        userAgentMode: String,
        customUserAgent: String?,
        subscriptionUploadBytes: Long?,
        subscriptionDownloadBytes: Long?,
        subscriptionTotalBytes: Long?,
        subscriptionExpireAt: Long?,
        subscriptionUpdatedAt: Long
    ): Int

    @Query("UPDATE nodes SET subscriptionSourceName = :name WHERE source = 'LOCAL_GROUP' AND subscriptionSourceId = :groupId")
    suspend fun updateLocalGroupNodeNames(groupId: String, name: String): Int

    @Transaction
    suspend fun updateNodeGroupMetadata(
        groupId: String,
        name: String,
        subscriptionUrl: String?,
        userAgentMode: String,
        customUserAgent: String?
    ): Boolean {
        if (
            updateNodeGroupMetadataFields(
                groupId,
                name,
                subscriptionUrl,
                userAgentMode,
                customUserAgent
            ) == 0
        ) return false
        updateLocalGroupNodeNames(groupId, name)
        return true
    }

    @Query(
        """
        UPDATE node_groups SET
            name = :name,
            subscriptionUrl = :subscriptionUrl,
            userAgentMode = :userAgentMode,
            customUserAgent = :customUserAgent
        WHERE id = :groupId
        """
    )
    suspend fun updateNodeGroupMetadataFields(
        groupId: String,
        name: String,
        subscriptionUrl: String?,
        userAgentMode: String,
        customUserAgent: String?
    ): Int

    @Transaction
    suspend fun replaceLocalGroupNodes(
        groupId: String,
        name: String,
        subscriptionUrl: String?,
        userAgentMode: String,
        customUserAgent: String?,
        subscriptionUploadBytes: Long?,
        subscriptionDownloadBytes: Long?,
        subscriptionTotalBytes: Long?,
        subscriptionExpireAt: Long?,
        subscriptionUpdatedAt: Long,
        nodes: List<Node>,
        members: List<NodeGroupMemberEntity>
    ): Boolean {
        if (
            updateNodeGroupWithSubscriptionInfo(
                groupId = groupId,
                name = name,
                subscriptionUrl = subscriptionUrl,
                userAgentMode = userAgentMode,
                customUserAgent = customUserAgent,
                subscriptionUploadBytes = subscriptionUploadBytes,
                subscriptionDownloadBytes = subscriptionDownloadBytes,
                subscriptionTotalBytes = subscriptionTotalBytes,
                subscriptionExpireAt = subscriptionExpireAt,
                subscriptionUpdatedAt = subscriptionUpdatedAt
            ) == 0
        ) return false
        updateLocalGroupNodeNames(groupId, name)
        deleteNodeGroupMembers(groupId)
        deleteLocalGroupNodes(groupId)
        if (nodes.isNotEmpty()) insertNodes(nodes)
        if (members.isNotEmpty()) insertNodeGroupMembers(members)
        return true
    }

    @Transaction
    suspend fun deleteNodeGroupWithNodes(groupId: String) {
        deleteNodeGroupMembers(groupId)
        deleteLocalGroupNodes(groupId)
        deleteNodeGroup(groupId)
    }

    @Query("DELETE FROM nodes WHERE id = :nodeId AND source = 'LOCAL_GROUP' AND subscriptionSourceId = :groupId")
    suspend fun deleteLocalGroupNode(groupId: String, nodeId: String): Int

    @Transaction
    suspend fun deleteLocalGroupNodeFromGroup(groupId: String, nodeId: String): Boolean {
        if (deleteNodeGroupMember(groupId, nodeId) == 0) return false
        return deleteLocalGroupNode(groupId, nodeId) > 0
    }

    @Transaction
    suspend fun replaceNodeGroupMembers(groupId: String, members: List<NodeGroupMemberEntity>) {
        deleteNodeGroupMembers(groupId)
        insertNodeGroupMembers(members)
    }

    @Query("SELECT nodeId FROM node_group_members WHERE groupId = :groupId ORDER BY sortOrder ASC")
    suspend fun getNodeGroupMemberIds(groupId: String): List<String>

    @Query("UPDATE nodes SET sortOrder = :sortOrder WHERE id = :nodeId")
    suspend fun updateNodeSortOrder(nodeId: String, sortOrder: Int): Int

    @Query("UPDATE node_group_members SET sortOrder = :sortOrder WHERE groupId = :groupId AND nodeId = :nodeId")
    suspend fun updateNodeGroupMemberSortOrder(
        groupId: String,
        nodeId: String,
        sortOrder: Int
    ): Int

    /** 按测试结果执行一次排序并保存顺序，后续测试结果变化时不自动重排。 */
    @Transaction
    suspend fun reorderNodesByTestResults(
        orderedNodeIds: List<String>,
        groupId: String? = null
    ): Boolean {
        if (orderedNodeIds.isEmpty() || orderedNodeIds.size != orderedNodeIds.toSet().size) {
            return false
        }
        if (groupId != null) {
            val memberIds = getNodeGroupMemberIds(groupId)
            if (memberIds.size != orderedNodeIds.size || memberIds.toSet() != orderedNodeIds.toSet()) {
                return false
            }
        }

        orderedNodeIds.forEachIndexed { index, nodeId ->
            check(updateNodeSortOrder(nodeId, index) > 0) {
                "Node disappeared while applying test-result order: $nodeId"
            }
            if (groupId != null) {
                check(updateNodeGroupMemberSortOrder(groupId, nodeId, index) > 0) {
                    "Group membership changed while applying test-result order: $nodeId"
                }
            }
        }
        return true
    }
    
    @Query("DELETE FROM nodes WHERE source = 'SUBSCRIPTION'")
    suspend fun deleteSubscriptionNodes()

    @Query("DELETE FROM nodes WHERE source = 'SUBSCRIPTION' AND subscriptionSourceId = :sourceId")
    suspend fun deleteSubscriptionNodesBySource(sourceId: String)

    @Query("DELETE FROM home_node_test_results WHERE nodeId = :nodeId")
    suspend fun deleteHomeNodeTestResults(nodeId: String): Int

    @Query("DELETE FROM nodes WHERE id = :nodeId AND source = 'SUBSCRIPTION' AND subscriptionSourceId = :sourceId")
    suspend fun deleteSubscriptionNodeRow(sourceId: String, nodeId: String): Int

    /** 直接删除本地节点记录和测试结果，订阅刷新仍可重新导入源中的节点。 */
    @Transaction
    suspend fun deleteSubscriptionNodeFromSource(sourceId: String, nodeId: String): Boolean {
        if (deleteSubscriptionNodeRow(sourceId, nodeId) == 0) return false
        deleteHomeNodeTestResults(nodeId)
        return true
    }

    @Query("DELETE FROM nodes WHERE id = :nodeId")
    suspend fun deleteNodeById(nodeId: String)

    @Transaction
    suspend fun replaceSubscriptionNodes(nodes: List<Node>) {
        deleteSubscriptionNodes()
        insertNodes(nodes)
    }

    @Transaction
    suspend fun replaceSubscriptionNodesBySource(sourceId: String, nodes: List<Node>) {
        deleteSubscriptionNodesBySource(sourceId)
        insertNodes(nodes)
    }
    
    @Query("UPDATE nodes SET tcpingLatency = :latency WHERE id = :nodeId")
    suspend fun updateTcpingResult(nodeId: String, latency: Int): Int

    @Transaction
    suspend fun updateTcpingResults(updates: List<NodeLatencyUpdate>, testedAt: Long): Int {
        return updates.sumOf { update ->
            val updatedRows = updateTcpingResult(
                update.nodeId, update.latency
            )
            if (updatedRows == 0) return@sumOf 0
            val stored = getHomeNodeTestResults(update.nodeId)
                ?: HomeNodeTestResultsEntity(nodeId = update.nodeId)
            saveHomeNodeTestResults(
                stored.copy(
                    tcpingLatency = update.latency,
                    lastTestStage = ManualGroupTestStage.TCPING.name,
                    updatedAt = testedAt
                )
            )
            updatedRows
        }
    }

    @Query("UPDATE nodes SET latency = :latency, urlTestLatency = :latency, isAvailable = :isAvailable, lastTestedAt = :testedAt WHERE id = :nodeId")
    suspend fun updateUrlTestResult(nodeId: String, latency: Int, isAvailable: Boolean, testedAt: Long): Int

    @Transaction
    suspend fun updateUrlTestResults(updates: List<NodeLatencyUpdate>, testedAt: Long): Int {
        return updates.sumOf { update ->
            val updatedRows = updateUrlTestResult(
                update.nodeId,
                update.latency,
                update.isAvailable,
                testedAt
            )
            if (updatedRows == 0) return@sumOf 0
            val stored = getHomeNodeTestResults(update.nodeId)
                ?: HomeNodeTestResultsEntity(nodeId = update.nodeId)
            saveHomeNodeTestResults(
                stored.copy(
                    urlTestLatency = update.latency,
                    lastTestStage = ManualGroupTestStage.URL_TEST.name,
                    updatedAt = testedAt
                )
            )
            updatedRows
        }
    }

    @Query("UPDATE nodes SET country = :country, countryName = :countryName WHERE id = :nodeId AND server = :server AND country IS NULL")
    suspend fun updateNodeLocation(nodeId: String, server: String, country: String?, countryName: String?): Int

    @Transaction
    suspend fun updateNodeLocations(updates: List<NodeLocationUpdate>): Int {
        return updates.sumOf { update ->
            updateNodeLocation(update.nodeId, update.server, update.country, update.countryName)
        }
    }

    @Query("SELECT * FROM home_node_test_results WHERE nodeId = :nodeId LIMIT 1")
    suspend fun getHomeNodeTestResults(nodeId: String): HomeNodeTestResultsEntity?

    @Query("SELECT * FROM home_node_test_results WHERE nodeId = :nodeId LIMIT 1")
    fun observeHomeNodeTestResults(nodeId: String): Flow<HomeNodeTestResultsEntity?>

    @Query("SELECT * FROM home_node_test_results")
    fun observeAllHomeNodeTestResults(): Flow<List<HomeNodeTestResultsEntity>>

    @Query(
        """
        UPDATE nodes SET
            latency = -1,
            tcpingLatency = -1,
            urlTestLatency = -1,
            isAvailable = 1,
            lastTestedAt = 0,
            downloadMbps = 0,
            uploadMbps = 0
        WHERE id IN (:nodeIds)
        """
    )
    suspend fun resetNodeTestFields(nodeIds: List<String>): Int

    @Query("DELETE FROM home_node_test_results WHERE nodeId IN (:nodeIds)")
    suspend fun deleteStoredNodeTestResults(nodeIds: List<String>): Int

    /** 将升级前缺少测试类型的记录按旧的全局展示项补齐。 */
    @Query(
        "UPDATE home_node_test_results SET lastTestStage = :stage " +
            "WHERE lastTestStage IS NULL"
    )
    suspend fun initializeMissingLastTestStages(stage: String): Int

    /** 清除节点列表展示的测试结果，并兼容 SQLite 的 IN 参数数量限制。 */
    @Transaction
    suspend fun clearNodeTestResults(nodeIds: List<String>): Int {
        var clearedNodeCount = 0
        nodeIds.distinct().chunked(900).forEach { chunk ->
            if (chunk.isNotEmpty()) {
                clearedNodeCount += resetNodeTestFields(chunk)
                deleteStoredNodeTestResults(chunk)
            }
        }
        return clearedNodeCount
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveHomeNodeTestResults(results: HomeNodeTestResultsEntity)

    @Transaction
    suspend fun saveUnlockTestResult(nodeId: String, resultJson: String) {
        if (getNodeById(nodeId) == null) return
        val stored = getHomeNodeTestResults(nodeId) ?: HomeNodeTestResultsEntity(nodeId = nodeId)
        saveHomeNodeTestResults(
            stored.copy(
                unlockTestResultJson = resultJson,
                lastTestStage = ManualGroupTestStage.IP_QUALITY.name,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    @Query("UPDATE nodes SET downloadMbps = :downloadMbps WHERE id = :nodeId")
    suspend fun updateNodeDownloadMbps(nodeId: String, downloadMbps: Float): Int

    @Transaction
    suspend fun updateDownloadMbps(nodeId: String, downloadMbps: Float, lowerBound: Boolean = false): Int {
        val updatedRows = updateNodeDownloadMbps(nodeId, downloadMbps)
        if (updatedRows == 0) return 0
        val stored = getHomeNodeTestResults(nodeId) ?: HomeNodeTestResultsEntity(nodeId = nodeId)
        saveHomeNodeTestResults(
            stored.copy(
                downloadMbps = downloadMbps,
                bandwidthLowerBound = lowerBound,
                lastTestStage = ManualGroupTestStage.BANDWIDTH.name,
                updatedAt = System.currentTimeMillis()
            )
        )
        return updatedRows
    }

}
