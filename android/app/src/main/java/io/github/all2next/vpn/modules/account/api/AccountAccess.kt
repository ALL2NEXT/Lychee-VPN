package io.github.all2next.vpn.modules.account.api

import io.github.all2next.vpn.shared.model.BackendSessionRef

/** Identifies the login that owns a request or a background task. */
internal interface AccountAccess {
    val activeSession: kotlinx.coroutines.flow.Flow<BackendSessionRef?>
    fun currentAccount(): AccountInfo?
    fun isOfflineMode(): Boolean
    fun deviceId(): String
    fun requestSession(): BackendSessionRef?
    suspend fun syncCurrentAccount(timeoutMs: Long = 25_000L, session: BackendSessionRef? = requestSession()): Result<AccountInfo>
}
