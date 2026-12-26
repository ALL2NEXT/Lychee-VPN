package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeGroupingMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow

data class NodeGroupingDetailRequest(
    val groupKey: NodeGroupKey,
    val groupName: String,
    val nodeId: String?
) {
    companion object {
        fun forCurrentNode(
            group: NodeGroupKey?, name: String, node: Node?, countryNodes: List<Node>
        ): NodeGroupingDetailRequest? {
            // 首页切换优选范围后，正在使用的线路仍可能属于原来的源。
            val sourceId = node?.subscriptionSourceId?.takeIf { it.isNotBlank() }
            if (node != null && sourceId != null) {
                val inRegion = group is NodeGroupKey.Country && countryNodes.any {
                    it.id == node.id && it.getCountryCode() == group.countryCode
                }
                val source = when (node.source) {
                    NodeSource.SUBSCRIPTION -> NodeGroupKey.Subscription(sourceId)
                    NodeSource.LOCAL_GROUP -> NodeGroupKey.Imported(sourceId)
                }
                if (!inRegion && group != source) {
                    return NodeGroupingDetailRequest(source, node.getConnectionGroupName(), node.id)
                }
            }
            return group?.let { NodeGroupingDetailRequest(it, name, node?.id) }
        }
    }
}

private sealed interface NodeGroupingDetail {
    data class Country(
        val countryCode: String,
        val countryName: String
    ) : NodeGroupingDetail

    data class Subscription(
        val sourceId: String,
        val sourceName: String
    ) : NodeGroupingDetail

    data class UserGroup(
        val groupId: String,
        val groupName: String
    ) : NodeGroupingDetail
}

private fun NodeGroupingDetail.toGroupKey(): NodeGroupKey = when (this) {
    is NodeGroupingDetail.Country -> NodeGroupKey.Country(countryCode)
    is NodeGroupingDetail.Subscription -> NodeGroupKey.Subscription(sourceId)
    is NodeGroupingDetail.UserGroup -> NodeGroupKey.Imported(groupId)
}

private val NodeGroupingDetailSaver = listSaver<NodeGroupingDetail?, String>(
    save = { detail ->
        when (detail) {
            is NodeGroupingDetail.Country ->
                listOf("country", detail.countryCode, detail.countryName)
            is NodeGroupingDetail.Subscription ->
                listOf("subscription", detail.sourceId, detail.sourceName)
            is NodeGroupingDetail.UserGroup ->
                listOf("user", detail.groupId, detail.groupName)
            null -> emptyList()
        }
    },
    restore = { saved ->
        when (saved.firstOrNull()) {
            "country" -> if (saved.size >= 3) {
                NodeGroupingDetail.Country(saved[1], saved[2])
            } else {
                null
            }
            "subscription" -> if (saved.size >= 3) {
                NodeGroupingDetail.Subscription(saved[1], saved[2])
            } else {
                null
            }
            "user" -> if (saved.size >= 3) {
                NodeGroupingDetail.UserGroup(saved[1], saved[2])
            } else {
                null
            }
            else -> null
        }
    }
)

/**
 * 节点分组的统一页面入口，根据底部导航显示地区组或仓库源。
 * 分组详情的页面状态由本模块维护。
 */
@Composable
internal fun NodeGroupingDestination(
    groupingMode: NodeGroupingMode,
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onGroupSelected: (NodeGroupKey) -> Unit,
    onNodeSelected: (Node, NodeGroupKey) -> Unit,
    onDeleteSubscriptionGroup: (String, (Boolean) -> Unit) -> Unit,
    onScanQrCode: () -> Unit,
    scannedSubscriptionText: String?,
    onScannedSubscriptionTextConsumed: () -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp = 16.dp,
    detailRequest: NodeGroupingDetailRequest? = null,
    onDetailRequestConsumed: (NodeGroupingDetailRequest) -> Unit = {}
) {
    val allSubscriptionNodes by screenState.allSubscriptionNodes.collectAsStateWithLifecycle()
    val countryGroupingNodes by screenState.countryGroupingNodes.collectAsStateWithLifecycle()
    var detail by rememberSaveable(
        groupingMode,
        stateSaver = NodeGroupingDetailSaver
    ) { mutableStateOf<NodeGroupingDetail?>(null) }
    var pendingNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    val groups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    var importId by rememberSaveable { mutableStateOf<String?>(null) }
    val target = groups.firstOrNull { it.id == importId && it.subscriptionUrl.isNullOrBlank() }
    if (target != null) {
        NodeImportDialog(
            group = target,
            onImport = screenState::importNodes,
            onScanQrCode = onScanQrCode,
            scannedSubscriptionText = scannedSubscriptionText,
            onScannedSubscriptionTextConsumed = onScannedSubscriptionTextConsumed,
            onClose = { importId = null }
        )
    }
    val closeDetail = {
        pendingNodeId = null
        detail = null
    }
    LaunchedEffect(detailRequest, groupingMode) {
        val request = detailRequest ?: return@LaunchedEffect
        pendingNodeId = request.nodeId
        detail = when (val groupKey = request.groupKey) {
            is NodeGroupKey.Country -> NodeGroupingDetail.Country(
                countryCode = groupKey.countryCode,
                countryName = request.groupName
            )
            is NodeGroupKey.Subscription -> NodeGroupingDetail.Subscription(
                sourceId = groupKey.sourceId,
                sourceName = request.groupName
            )
            is NodeGroupKey.Imported -> NodeGroupingDetail.UserGroup(
                groupId = groupKey.groupId,
                groupName = request.groupName
            )
        }
        onDetailRequestConsumed(request)
    }

    // 线路详情标题显示当前分组名称，测速阶段状态不再替换标题栏副标题。
    when (val currentDetail = detail) {
        is NodeGroupingDetail.Country -> {
            val countryNodes = remember(countryGroupingNodes, currentDetail.countryCode) {
                countryGroupingNodes.filter {
                    it.getCountryCode() == currentDetail.countryCode
                }
            }
            SubscriptionGroupingDestination(
                screenState = screenState,
                nodesOverride = countryNodes,
                targetNodeId = pendingNodeId,
                onTargetHandled = { pendingNodeId = null },
                screenTitle = currentDetail.countryName,
                onNodeSelected = { node -> onNodeSelected(node, currentDetail.toGroupKey()) },
                onBack = closeDetail,
                showBackNavigation = true,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents
            )
        }

        is NodeGroupingDetail.Subscription -> {
            val subscriptionNodes = remember(
                allSubscriptionNodes,
                currentDetail.sourceId
            ) {
                allSubscriptionNodes
                    .filter { it.subscriptionSourceId == currentDetail.sourceId }
            }
            SubscriptionGroupingDestination(
                screenState = screenState,
                nodesOverride = subscriptionNodes,
                targetNodeId = pendingNodeId,
                onTargetHandled = { pendingNodeId = null },
                screenTitle = currentDetail.sourceName,
                onNodeSelected = { node -> onNodeSelected(node, currentDetail.toGroupKey()) },
                onBack = closeDetail,
                showBackNavigation = true,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents
            )
        }

        is NodeGroupingDetail.UserGroup -> {
            val groupNodes by remember(currentDetail.groupId) {
                screenState.observeNodeGroupNodes(currentDetail.groupId)
            }.collectAsStateWithLifecycle(initialValue = emptyList())
            SubscriptionGroupingDestination(
                screenState = screenState,
                nodesOverride = groupNodes,
                targetNodeId = pendingNodeId,
                onTargetHandled = { pendingNodeId = null },
                screenTitle = currentDetail.groupName,
                personalGroupId = currentDetail.groupId,
                onImport = groups.firstOrNull {
                    it.id == currentDetail.toGroupKey().value && it.subscriptionUrl.isNullOrBlank()
                }?.let { group -> { importId = group.id } },
                onNodeSelected = { node -> onNodeSelected(node, currentDetail.toGroupKey()) },
                onBack = closeDetail,
                showBackNavigation = true,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents
            )
        }

        null -> when (groupingMode) {
            NodeGroupingMode.REGION -> CountryGroupingDestination(
                screenState = screenState,
                onCountrySelected = { onGroupSelected(NodeGroupKey.Country(it)) },
                onViewCountryDetails = { country ->
                    detail = NodeGroupingDetail.Country(country.code, country.name)
                },
                onBack = onBack,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents
            )

            NodeGroupingMode.WAREHOUSE -> SubscriptionGroupSelectionDestination(
                screenState = screenState,
                // 点按更新主页筛选范围，长按弹窗中的「详情」进入订阅线路列表。
                onSubscriptionSelected = { group ->
                    onGroupSelected(NodeGroupKey.Subscription(group.sourceId))
                },
                onViewSubscriptionDetails = { group ->
                    detail = NodeGroupingDetail.Subscription(group.sourceId, group.name)
                },
                onUserGroupSelected = { group ->
                    onGroupSelected(NodeGroupKey.Imported(group.id.removePrefix("imported:")))
                },
                onViewUserGroupDetails = { group ->
                    detail = NodeGroupingDetail.UserGroup(
                        groupId = group.id.removePrefix("imported:"),
                        groupName = group.name
                    )
                },
                onImport = { importId = it.id },
                onDeleteSubscriptionGroup = onDeleteSubscriptionGroup,
                onBack = onBack,
                bottomContentPadding = bottomContentPadding,
                reselectEvents = reselectEvents
            )
        }
    }
}
