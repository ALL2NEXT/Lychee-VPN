package io.github.all2next.vpn.modules.node.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupingMode
import io.github.all2next.vpn.modules.node.api.RegionLookupMethod
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal class NodeSelectionPreferences(
    context: Context,
    private val store: DataStore<Preferences> = context.settingsDataStore
) {
    companion object {
        private val AUTO_SELECT = booleanPreferencesKey("auto_select_line")
        private val SELECTED_NODE_ID = stringPreferencesKey("selected_node_id")
        private val SELECTED_SUBSCRIPTION_SOURCE_ID = stringPreferencesKey("selected_subscription_source_id")
        private val SELECTED_COUNTRY_CODE = stringPreferencesKey("selected_country_code")
        private val COUNTRY_GROUPING_SOURCE_IDS =
            stringSetPreferencesKey("country_grouping_source_ids")
        private val WAREHOUSE_GROUPING_COUNTRY_CODES =
            stringSetPreferencesKey("warehouse_grouping_country_codes")
        private val NODE_GROUPING_MODE = stringPreferencesKey("node_grouping_mode")
        private val SELECTED_NODE_GROUP_ID = stringPreferencesKey("selected_node_group_id")
        private val REGION_LOOKUP_METHODS = stringPreferencesKey("region_lookup_methods")
    }

    val autoSelect: Flow<Boolean> = store.data.map { it[AUTO_SELECT] ?: false }

    suspend fun setAutoSelect(enabled: Boolean) {
        store.edit { it[AUTO_SELECT] = enabled }
    }

    val selectedNodeId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_NODE_ID]
    }

    /** 统一的当前节点组标识。 */
    val selectedNodeGroupId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_NODE_GROUP_ID]?.takeIf(String::isNotBlank)
    }

    val selectedSubscriptionSourceId: Flow<String?> = store.data.map { preferences ->
        preferences[SELECTED_SUBSCRIPTION_SOURCE_ID]
    }

    /** 地区页选中的国家代码；存在时主页智能测试跨订阅组限定到该地区。 */
    val selectedCountryCode: Flow<String?> = store.data.map { preferences ->
        CountryCodeResolver.normalizeCountryCode(preferences[SELECTED_COUNTRY_CODE])
    }

    /** 仓库源地区筛选；null 表示默认包含全部仓库源。 */
    val countryGroupingSourceIds: Flow<Set<String>?> =
        store.data.map { preferences ->
            preferences[COUNTRY_GROUPING_SOURCE_IDS]?.toSet()
        }

    suspend fun setCountryGroupingSourceIds(sourceIds: Set<String>?) {
        store.edit { preferences ->
            if (sourceIds == null) {
                preferences.remove(COUNTRY_GROUPING_SOURCE_IDS)
            } else {
                preferences[COUNTRY_GROUPING_SOURCE_IDS] = sourceIds.toSet()
            }
        }
    }

    /** 仓库源地区筛选；null 表示默认包含全部地区。 */
    val warehouseGroupingCountryCodes: Flow<Set<String>?> =
        store.data.map { preferences ->
            preferences[WAREHOUSE_GROUPING_COUNTRY_CODES]
                ?.mapNotNull(CountryCodeResolver::normalizeCountryCode)
                ?.toSet()
        }

    suspend fun setWarehouseGroupingCountryCodes(countryCodes: Set<String>?) {
        val normalizedCodes = countryCodes
            ?.mapNotNull(CountryCodeResolver::normalizeCountryCode)
            ?.toSet()
        store.edit { preferences ->
            if (normalizedCodes == null) {
                preferences.remove(WAREHOUSE_GROUPING_COUNTRY_CODES)
            } else {
                preferences[WAREHOUSE_GROUPING_COUNTRY_CODES] = normalizedCodes
            }
        }
    }

    val nodeGroupingMode: Flow<NodeGroupingMode> = store.data.map { preferences ->
        when (preferences[NODE_GROUPING_MODE]) {
            "COUNTRY", "REGION" -> NodeGroupingMode.REGION
            "SUBSCRIPTION", "WAREHOUSE" -> NodeGroupingMode.WAREHOUSE
            else -> NodeGroupingMode.REGION
        }
    }

    suspend fun setSelectedNodeId(nodeId: String?) {
        store.edit { preferences ->
            if (nodeId == null) {
                preferences.remove(SELECTED_NODE_ID)
            } else {
                preferences[SELECTED_NODE_ID] = nodeId
            }
        }
    }

    suspend fun setSelectedNodeGroupId(groupId: String?) {
        store.edit { preferences ->
            if (groupId.isNullOrBlank()) {
                preferences.remove(SELECTED_NODE_GROUP_ID)
            } else {
                preferences[SELECTED_NODE_GROUP_ID] = groupId
            }
        }
    }

    /** 分组和旧筛选字段一次保存，避免观察者读到混合状态。 */
    suspend fun setSelectedNodeGroup(group: NodeGroupKey, nodeId: String? = null) {
        store.edit { preferences ->
            if (preferences[SELECTED_NODE_GROUP_ID] != group.value) {
                preferences.remove(SELECTED_NODE_ID)
            }
            preferences[SELECTED_NODE_GROUP_ID] = group.value
            if (nodeId != null) {
                preferences[SELECTED_NODE_ID] = nodeId
                preferences[AUTO_SELECT] = false
            }
            when (group) {
                is NodeGroupKey.Subscription -> {
                    preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = group.sourceId
                    preferences.remove(SELECTED_COUNTRY_CODE)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Imported -> {
                    preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
                    preferences.remove(SELECTED_COUNTRY_CODE)
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.WAREHOUSE.name
                }
                is NodeGroupKey.Country -> {
                    preferences[SELECTED_COUNTRY_CODE] = group.countryCode
                    preferences[NODE_GROUPING_MODE] = NodeGroupingMode.REGION.name
                }
            }
        }
    }

    /** 地区组查询规则按卡片顺序保存在本机。 */
    val regionLookupMethods: Flow<List<RegionLookupMethod>> = store.data.map { preferences ->
        if (preferences.contains(REGION_LOOKUP_METHODS)) {
            decodeRegionLookupMethods(preferences[REGION_LOOKUP_METHODS].orEmpty())
        } else {
            RegionLookupMethod.defaultRules
        }
    }

    suspend fun setRegionLookupMethods(methods: List<RegionLookupMethod>) {
        val normalizedMethods = methods.distinct()
        store.edit { preferences ->
            preferences[REGION_LOOKUP_METHODS] = normalizedMethods.joinToString(",") {
                it.name
            }
        }
    }

    private fun decodeRegionLookupMethods(serialized: String): List<RegionLookupMethod> =
        serialized.split(',')
            .mapNotNull { value ->
                RegionLookupMethod.entries.firstOrNull { it.name == value }
            }
            .distinct()

    suspend fun setSelectedSubscriptionSourceId(sourceId: String?) {
        store.edit { preferences ->
            if (sourceId.isNullOrBlank()) {
                preferences.remove(SELECTED_SUBSCRIPTION_SOURCE_ID)
            } else {
                preferences[SELECTED_SUBSCRIPTION_SOURCE_ID] = sourceId
            }
        }
    }

    suspend fun setSelectedCountryCode(countryCode: String?) {
        val normalizedCode = CountryCodeResolver.normalizeCountryCode(countryCode)
        store.edit { preferences ->
            if (normalizedCode == null) {
                preferences.remove(SELECTED_COUNTRY_CODE)
            } else {
                preferences[SELECTED_COUNTRY_CODE] = normalizedCode
            }
        }
    }

    suspend fun setNodeGroupingMode(mode: NodeGroupingMode) {
        store.edit { preferences ->
            preferences[NODE_GROUPING_MODE] = mode.name
        }
    }
}
