package io.github.all2next.vpn.core.datastore

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

internal val POLICY_SELECTORS = stringSetPreferencesKey("policy_selectors")
internal val POLICY_UNFOLDED = stringSetPreferencesKey("policy_unfolded")
internal val COUNTRY_GROUPING_SOURCE_IDS = stringSetPreferencesKey("country_grouping_source_ids")
internal val REGION_GROUPING_SOURCE_IDS = stringSetPreferencesKey("region_grouping_source_ids")
internal val GROUP_MANUAL_NODES = stringSetPreferencesKey("group_connection_nodes")
internal val GROUP_AUTOMATIC_MODES = stringSetPreferencesKey("group_url_test_modes")
internal val SELECTED_NODE_GROUP_ID = stringPreferencesKey("selected_node_group_id")
internal val SELECTED_NODE_ID = stringPreferencesKey("selected_node_id")
internal val SELECTED_SUBSCRIPTION_SOURCE_ID = stringPreferencesKey("selected_subscription_source_id")
internal val SELECTED_COUNTRY_CODE = stringPreferencesKey("selected_country_code")
internal val NODE_GROUPING_MODE = stringPreferencesKey("node_grouping_mode")
internal val SMART_ROUTING_RULES_JSON = stringPreferencesKey("smart_routing_rules_json")
internal val GLOBAL_ROUTING_RULES_JSON = stringPreferencesKey("global_routing_rules_json")
