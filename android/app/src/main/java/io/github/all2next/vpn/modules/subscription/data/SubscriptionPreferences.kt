package io.github.all2next.vpn.modules.subscription.data

import android.content.Context
import io.github.all2next.vpn.core.datastore.settingsDataStore
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private const val AUTO_REFRESH_SOURCE_PREFIX = "auto_refresh_source_on_startup:"
private val SUBSCRIPTION_LIST_JSON = stringPreferencesKey("subscription_list_json")
private val SUBSCRIPTION_LIST_SCOPE = stringPreferencesKey("subscription_list_scope")
private val OFFICIAL_SUBSCRIPTION_VERSIONS =
    stringPreferencesKey("official_subscription_versions")
private val OFFICIAL_SUBSCRIPTION_VERSIONS_SCOPE =
    stringPreferencesKey("official_subscription_versions_scope")

internal class SubscriptionPreferences(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsDataStore)

    fun subscriptionListJson(scope: String): Flow<String?> = store.data.map { preferences ->
        preferences[SUBSCRIPTION_LIST_JSON].takeIf { preferences[SUBSCRIPTION_LIST_SCOPE] == scope }
    }

    suspend fun subscriptionListScope(): String? = store.data.first()[SUBSCRIPTION_LIST_SCOPE]

    suspend fun setSubscriptionList(json: String, scope: String) {
        store.edit { preferences ->
            preferences[SUBSCRIPTION_LIST_JSON] = json
            preferences[SUBSCRIPTION_LIST_SCOPE] = scope
        }
    }

    suspend fun clearSubscriptionList() {
        store.edit { preferences ->
            preferences.remove(SUBSCRIPTION_LIST_JSON)
            preferences.remove(SUBSCRIPTION_LIST_SCOPE)
        }
    }

    suspend fun officialSubscriptionVersions(scope: String): Map<String, Long>? {
        val preferences = store.data.first()
        if (preferences[OFFICIAL_SUBSCRIPTION_VERSIONS_SCOPE] != scope) return null
        val encoded = preferences[OFFICIAL_SUBSCRIPTION_VERSIONS] ?: return null
        return runCatching {
            val json = JSONObject(encoded)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val subscriptionId = keys.next()
                    val version = json.optLong(subscriptionId, -1L)
                    if (version >= 0L) put(subscriptionId, version)
                }
            }
        }.getOrNull()
    }

    suspend fun setOfficialSubscriptionVersions(versions: Map<String, Long>, scope: String) {
        store.edit { preferences ->
            preferences[OFFICIAL_SUBSCRIPTION_VERSIONS] = JSONObject().apply {
                versions.forEach { (subscriptionId, version) -> put(subscriptionId, version.coerceAtLeast(0L)) }
            }.toString()
            preferences[OFFICIAL_SUBSCRIPTION_VERSIONS_SCOPE] = scope
        }
    }

    /** Per-source overrides; absent entries use the source type's default. */
    val autoRefreshOnStartupOverrides: Flow<Map<String, Boolean>> = store.data.map { preferences ->
        preferences.asMap().mapNotNull { (key, value) ->
            key.name.takeIf { it.startsWith(AUTO_REFRESH_SOURCE_PREFIX) }
                ?.removePrefix(AUTO_REFRESH_SOURCE_PREFIX)
                ?.let { sourceId -> (value as? Boolean)?.let { sourceId to it } }
        }.toMap()
    }

    private val keepDuplicates = stringSetPreferencesKey("personal_sources_keep_duplicates")
    val duplicateSources = store.data.map { it[keepDuplicates].orEmpty() }

    suspend fun saveOptions(id: String, autoRefresh: Boolean, deduplicate: Boolean) {
        store.edit {
            it[booleanPreferencesKey(AUTO_REFRESH_SOURCE_PREFIX + id)] = autoRefresh
            val ids = it[keepDuplicates].orEmpty()
            it[keepDuplicates] = if (deduplicate) ids - id else ids + id
        }
    }

    suspend fun removeOptions(id: String) {
        store.edit {
            it.remove(booleanPreferencesKey(AUTO_REFRESH_SOURCE_PREFIX + id))
            it[keepDuplicates] = it[keepDuplicates].orEmpty() - id
        }
    }
}
