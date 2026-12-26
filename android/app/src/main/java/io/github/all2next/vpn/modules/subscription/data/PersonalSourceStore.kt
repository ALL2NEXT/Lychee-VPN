package io.github.all2next.vpn.modules.subscription.data

import io.github.all2next.vpn.core.database.NodeDao
import io.github.all2next.vpn.core.database.toEntity
import io.github.all2next.vpn.core.database.NodeGroupEntity
import io.github.all2next.vpn.core.database.NodeGroupMemberEntity
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupStorageType
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.NodeGroupType
import io.github.all2next.vpn.shared.model.PersonalSourceIconMode
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.WarehouseGroupType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

internal data class PersonalSource(
    val id: String,
    val name: String,
    val type: String = NodeGroupStorageType.IMPORTED.name,
    val subscriptionUrl: String? = null,
    val subscriptionUploadBytes: Long? = null,
    val subscriptionDownloadBytes: Long? = null,
    val subscriptionTotalBytes: Long? = null,
    val subscriptionExpireAt: Long? = null,
    val subscriptionUpdatedAt: Long = 0L,
    val createdAt: Long = 0L,
    val iconMode: String = PersonalSourceIconMode.AUTO_REMOTE.name,
    val customIconUrl: String? = null,
    val localIconFile: String? = null,
    val userAgentMode: String = PersonalSourceUserAgentMode.AUTO.name,
    val customUserAgent: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class PersonalSourceStore(private val openDao: suspend () -> NodeDao) {
    private val dao = flow { emit(openDao()) }

    val summaries = dao.flatMapLatest { it.getUserSubscriptionGroupsWithCount() }.map { groups ->
        groups.map { (group, count) ->
            group.id to NodeGroupSummary(
                id = NodeGroupKey.Imported(group.id).value,
                name = group.name,
                type = NodeGroupType.WAREHOUSE,
                warehouseType = WarehouseGroupType.PERSONAL,
                nodeCount = count,
                subscriptionUrl = group.subscriptionUrl,
                subscriptionUploadBytes = group.subscriptionUploadBytes,
                subscriptionDownloadBytes = group.subscriptionDownloadBytes,
                subscriptionTotalBytes = group.subscriptionTotalBytes,
                subscriptionExpireAt = group.subscriptionExpireAt,
                iconMode = group.iconMode,
                customIconUrl = group.customIconUrl,
                localIconFile = group.localIconFile,
                userAgentMode = group.userAgentMode,
                customUserAgent = group.customUserAgent,
                subscriptionUpdatedAt = group.subscriptionUpdatedAt.takeIf { it > 0L }
                    ?: group.createdAt.takeIf { it > 0L }
            )
        }
    }

    suspend fun read(groupId: String): PersonalSource? = openDao().getNodeGroupById(groupId)?.toSource()

    suspend fun readAll(): List<PersonalSource> = openDao().getUserSubscriptionGroups().first().map { it.toSource() }

    suspend fun nodes(groupId: String): List<Node> = openDao().getNodesByGroup(groupId).first()

    suspend fun create(group: PersonalSource, nodes: List<Node>) {
        openDao().insertNodeGroupWithNodes(group.toEntity(), nodes, memberRows(group.id, nodes))
    }

    suspend fun append(groupId: String, nodes: List<Node>, offset: Int) {
        openDao().appendNodesToGroup(nodes, memberRows(groupId, nodes, offset))
    }

    suspend fun saveNode(node: Node) = openDao().updateGroupNode(node.toEntity()) > 0

    suspend fun deleteNode(groupId: String, nodeId: String) = openDao().deleteLocalGroupNodeFromGroup(groupId, nodeId)

    suspend fun updateNodeGroupMetadata(
        groupId: String,
        name: String,
        subscriptionUrl: String?,
        userAgentMode: String,
        customUserAgent: String?
    ) = openDao().updateNodeGroupMetadata(groupId, name, subscriptionUrl, userAgentMode, customUserAgent)

    suspend fun replace(group: PersonalSource, nodes: List<Node>): Boolean =
        openDao().replaceLocalGroupNodes(
            groupId = group.id,
            name = group.name,
            subscriptionUrl = group.subscriptionUrl,
            userAgentMode = group.userAgentMode,
            customUserAgent = group.customUserAgent,
            subscriptionUploadBytes = group.subscriptionUploadBytes,
            subscriptionDownloadBytes = group.subscriptionDownloadBytes,
            subscriptionTotalBytes = group.subscriptionTotalBytes,
            subscriptionExpireAt = group.subscriptionExpireAt,
            subscriptionUpdatedAt = group.subscriptionUpdatedAt,
            nodes = nodes,
            members = memberRows(group.id, nodes)
        )

    suspend fun move(groupId: String, up: Boolean) = openDao().moveGroup(groupId, up)

    suspend fun delete(groupId: String) = openDao().deleteNodeGroupWithNodes(groupId)

    suspend fun updateNodeGroupIcon(groupId: String, iconMode: String, customIconUrl: String?, localIconFile: String?) =
        openDao().updateNodeGroupIcon(groupId, iconMode, customIconUrl, localIconFile)

    private fun memberRows(groupId: String, nodes: List<Node>, offset: Int = 0) =
        nodes.mapIndexed { index, node -> NodeGroupMemberEntity(groupId, node.id, offset + index) }

    private fun NodeGroupEntity.toSource() = PersonalSource(
        id = id,
        name = name,
        type = type,
        subscriptionUrl = subscriptionUrl,
        subscriptionUploadBytes = subscriptionUploadBytes,
        subscriptionDownloadBytes = subscriptionDownloadBytes,
        subscriptionTotalBytes = subscriptionTotalBytes,
        subscriptionExpireAt = subscriptionExpireAt,
        subscriptionUpdatedAt = subscriptionUpdatedAt,
        createdAt = createdAt,
        iconMode = iconMode,
        customIconUrl = customIconUrl,
        localIconFile = localIconFile,
        userAgentMode = userAgentMode,
        customUserAgent = customUserAgent
    )

    private fun PersonalSource.toEntity() = NodeGroupEntity(
        id = id,
        name = name,
        type = type,
        subscriptionUrl = subscriptionUrl,
        subscriptionUploadBytes = subscriptionUploadBytes,
        subscriptionDownloadBytes = subscriptionDownloadBytes,
        subscriptionTotalBytes = subscriptionTotalBytes,
        subscriptionExpireAt = subscriptionExpireAt,
        subscriptionUpdatedAt = subscriptionUpdatedAt,
        createdAt = createdAt,
        iconMode = iconMode,
        customIconUrl = customIconUrl,
        localIconFile = localIconFile,
        userAgentMode = userAgentMode,
        customUserAgent = customUserAgent
    )
}
