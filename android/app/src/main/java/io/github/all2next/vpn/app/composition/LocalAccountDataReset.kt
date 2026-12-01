package io.github.all2next.vpn.app.composition

import android.content.Context
import androidx.datastore.preferences.core.edit
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.database.DatabasePassphraseManager
import io.github.all2next.vpn.core.datastore.settingsDataStore
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun clearLocalAccountData(context: Context) {
    withContext(Dispatchers.IO) {
        context.settingsDataStore.edit { it.clear() }
        context.deleteSharedPreferences("rule_manager")
        AppConfig.resetBackendUrl(context)
        File(context.filesDir, "sing-box").deleteRecursively()
        AppDatabase.clearAndClose(context)
        DatabasePassphraseManager.clear(context)
    }
}
