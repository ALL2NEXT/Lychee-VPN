package io.github.all2next.vpn.modules.connection.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverDetectionCard
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverGroupOption
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverTransferCard
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun FailoverSettingsScreen(
    connection: ConnectionActions,
    nodes: NodeGroups,
    userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>,
    onBack: () -> Unit
) {
    val currentNode by nodes.currentNode.collectAsStateWithLifecycle()
    val failoverSettings by connection.failoverSettings.collectAsStateWithLifecycle()
    val failoverStatus by connection.failoverRuntimeStatus.collectAsStateWithLifecycle()
    val availableNodes by nodes.allWarehouseNodes.collectAsStateWithLifecycle()
    val subscriptionGroups by nodes.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by userSubscriptionGroups.collectAsStateWithLifecycle()
    val countryOptions by nodes.countryOptions.collectAsStateWithLifecycle()
    val failoverGroups = remember(availableNodes, subscriptionGroups, personalGroups, countryOptions) {
        buildList {
            subscriptionGroups.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = NodeGroupKey.Subscription(group.sourceId).value,
                        name = "官方源 · ${group.name}",
                        nodeCount = availableNodes.count { it.subscriptionSourceId == group.sourceId }
                    )
                )
            }
            personalGroups.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = group.id,
                        name = "私人源 · ${group.name}",
                        nodeCount = group.nodeCount
                    )
                )
            }
            countryOptions.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = NodeGroupKey.Country(group.code).value,
                        name = "地区组 · ${group.name}",
                        nodeCount = group.nodeCount
                    )
                )
            }
        }.filter { it.nodeCount > 0 }.distinctBy(FailoverGroupOption::id)
    }

    AppScreenScaffold(
        title = "故障转移",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsListSectionHeader("故障转移")
            SettingsListSwitchRow(
                icon = Icons.Outlined.Refresh,
                title = "启用自动故障转移",
                subtitle = "VPN 连续探测失败时切换到指定线路或节点组。",
                checked = failoverSettings.detection.enabled,
                onCheckedChange = connection::setFailoverDetectionEnabled
            )
            SettingsListSectionHeader("故障检测")
            FailoverDetectionCard(
                settings = failoverSettings.detection,
                runtimeStatus = failoverStatus,
                onSave = connection::setFailoverDetection
            )
            SettingsListSectionHeader("故障后切换")
            FailoverTransferCard(
                settings = failoverSettings.transfer,
                currentNodeId = currentNode?.id,
                nodes = availableNodes,
                groups = failoverGroups,
                observeGroupNodes = nodes::observeFailoverTargetGroupNodes,
                onChange = connection::setFailoverTransferStrategy
            )
        }
    }
}
