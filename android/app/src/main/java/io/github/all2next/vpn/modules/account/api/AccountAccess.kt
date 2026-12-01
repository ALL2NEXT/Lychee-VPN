package io.github.all2next.vpn.modules.account.api

/** Account identity and synchronization used by authenticated client requests. */
internal interface AccountAccess {
    fun currentAccount(): AccountInfo?
    fun isOfflineMode(): Boolean
    fun accountId(): String
    suspend fun syncCurrentAccount(timeoutMs: Long = 25_000L): Result<AccountInfo>
}
