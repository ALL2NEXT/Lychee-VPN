package io.github.all2next.vpn.modules.node.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import io.github.all2next.vpn.core.datastore.GROUP_AUTOMATIC_MODES
import io.github.all2next.vpn.core.datastore.GROUP_MANUAL_NODES
import io.github.all2next.vpn.core.datastore.NODE_GROUPING_MODE
import io.github.all2next.vpn.core.datastore.REGION_GROUPING_SOURCE_IDS
import io.github.all2next.vpn.core.datastore.SELECTED_NODE_GROUP_ID
import io.github.all2next.vpn.core.datastore.SELECTED_NODE_ID
import io.github.all2next.vpn.core.datastore.SELECTED_SUBSCRIPTION_SOURCE_ID
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class NodeSelectionPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        fun decode(preferences: Preferences): ConnectionSettings {
            val selectedSubscription = preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
                ?.takeIf(String::isNotBlank)
                ?.let(NodeGroupKey::Subscription)
            val selectedGroup = NodeGroupKey.parse(preferences[SELECTED_NODE_GROUP_ID])
                ?: selectedSubscription
            return ConnectionSettings(
                selectedGroup = selectedGroup,
                manualNodeIds = parseAssignments(preferences[GROUP_MANUAL_NODES]),
                automaticGroups = preferences[GROUP_AUTOMATIC_MODES].orEmpty(),
                sources = preferences[REGION_GROUPING_SOURCE_IDS]?.toSet(),
                test = NodeTestPreferences.decode(preferences)
            )
        }

        internal fun parseAssignments(entries: Set<String>?): Map<String, String> =
            entries.orEmpty().mapNotNull { entry ->
                val separator = entry.indexOf('=')
                if (separator <= 0) null else entry.substring(0, separator) to entry.substring(separator + 1)
            }.toMap()

        private fun encodeAssignments(values: Map<String, String>): Set<String> =
            values.mapTo(mutableSetOf()) { (key, value) -> "$key=$value" }
    }

    val connection: Flow<ConnectionSettings> = store.data.map(::decode)

    suspend fun saveConnectionState(
        group: NodeGroupKey,
        nodeId: String?,
        automatic: Boolean
    ) {
        store.edit { preferences ->
            preferences[SELECTED_NODE_GROUP_ID] = group.value
            val manual = parseAssignments(preferences[GROUP_MANUAL_NODES]).toMutableMap()
            if (nodeId != null) manual[group.value] = nodeId
            preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
            val automaticGroups = preferences[GROUP_AUTOMATIC_MODES].orEmpty().toMutableSet()
            if (automatic) automaticGroups += group.value else automaticGroups -= group.value
            preferences[GROUP_AUTOMATIC_MODES] = automaticGroups
            preferences.remove(SELECTED_NODE_ID)
            when (group) {
                is NodeGroupKey.Subscription -> {
                    preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = group.sourceId
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Imported -> {
                    preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Region -> {
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.REGION.name
                }
            }
        }
    }

    suspend fun setSelectedNodeGroup(group: NodeGroupKey, nodeId: String? = null) {
        store.edit { preferences ->
            preferences[SELECTED_NODE_GROUP_ID] = group.value
            if (nodeId != null) {
                val manual = parseAssignments(preferences[GROUP_MANUAL_NODES]).toMutableMap()
                manual[group.value] = nodeId
                preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
                preferences.remove(SELECTED_NODE_ID)
            }
            when (group) {
                is NodeGroupKey.Subscription -> {
                    preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = group.sourceId
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Imported -> {
                    preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Region -> {
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.REGION.name
                }
            }
        }
    }

    suspend fun setSelectedNodeId(nodeId: String?) {
        store.edit { preferences ->
            val group = NodeGroupKey.parse(preferences[SELECTED_NODE_GROUP_ID])
                ?: preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
                    ?.takeIf(String::isNotBlank)
                    ?.let(NodeGroupKey::Subscription)
            if (nodeId == null) {
                if (group != null) {
                    val manual = parseAssignments(preferences[GROUP_MANUAL_NODES]).toMutableMap()
                    manual.remove(group.value)
                    preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
                }
                preferences.remove(SELECTED_NODE_ID)
            } else {
                checkNotNull(group) { "选择节点前必须先确定分组" }
                val manual = parseAssignments(preferences[GROUP_MANUAL_NODES]).toMutableMap()
                manual[group.value] = nodeId
                preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
                preferences.remove(SELECTED_NODE_ID)
            }
        }
    }

    suspend fun setSelectedNodeGroupId(groupId: String?) {
        store.edit { preferences ->
            if (groupId.isNullOrBlank()) {
                preferences.remove(SELECTED_NODE_GROUP_ID)
            } else {
                preferences[SELECTED_NODE_GROUP_ID] = NodeGroupKey.parse(groupId)?.value ?: groupId
            }
        }
    }

    suspend fun clearManualNode(nodeId: String) {
        store.edit { preferences ->
            val manual = parseAssignments(preferences[GROUP_MANUAL_NODES])
                .filterValues { it != nodeId }
            preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
        }
    }

    suspend fun removeGroupState(group: NodeGroupKey) {
        store.edit { preferences ->
            val manual = parseAssignments(preferences[GROUP_MANUAL_NODES]) - group.value
            preferences[GROUP_MANUAL_NODES] = encodeAssignments(manual)
            preferences[GROUP_AUTOMATIC_MODES] =
                preferences[GROUP_AUTOMATIC_MODES].orEmpty() - group.value
            if (preferences[SELECTED_NODE_GROUP_ID] == group.value) {
                preferences.remove(SELECTED_NODE_GROUP_ID)
            }
        }
    }

    suspend fun setRegionGroupingSourceIds(sourceIds: Set<String>?) {
        store.edit { preferences ->
            if (sourceIds == null) preferences.remove(REGION_GROUPING_SOURCE_IDS)
            else preferences[REGION_GROUPING_SOURCE_IDS] = sourceIds
        }
    }

    suspend fun setSelectedSubscriptionSourceId(sourceId: String?) {
        store.edit { preferences ->
            if (sourceId.isNullOrBlank()) preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
            else preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = sourceId
        }
    }

    suspend fun setNodeGroupingMode(mode: NodeGroupingMode) {
        store.edit { preferences -> preferences[NODE_GROUPING_MODE] = mode.name }
    }

    val selectedNodeGroupId: Flow<String?> = store.data.map { preferences ->
        NodeGroupKey.parse(preferences[SELECTED_NODE_GROUP_ID])?.value
            ?: preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
                ?.takeIf(String::isNotBlank)
                ?.let { NodeGroupKey.Subscription(it).value }
    }

    val selectedNodeId: Flow<String?> = store.data.map { preferences ->
        val settings = decode(preferences)
        settings.manualNodeId(settings.selectedGroup)
    }

    val selectedSubscriptionSourceId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
    }

    val regionGroupingSourceIds: Flow<Set<String>?> = store.data.map { preferences ->
        preferences[REGION_GROUPING_SOURCE_IDS]?.toSet()
    }

    val nodeGroupingMode: Flow<NodeGroupingMode> = store.data.map { preferences ->
        when (preferences[NODE_GROUPING_MODE]) {
            "COUNTRY", "REGION" -> NodeGroupingMode.REGION
            "SUBSCRIPTION", "WAREHOUSE" -> NodeGroupingMode.WAREHOUSE
            else -> NodeGroupingMode.REGION
        }
    }
}
