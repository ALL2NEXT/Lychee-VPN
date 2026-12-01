package io.github.all2next.vpn.core.database

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/** Starts opening SQLCipher off the main thread and shares the result with the activity's stores. */
internal fun preloadNodeDao(context: Context, scope: CoroutineScope): suspend () -> NodeDao {
    val opened = scope.async(Dispatchers.IO) { AppDatabase.getInstance(context).nodeDao() }
    return { opened.await() }
}
