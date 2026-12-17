package io.github.all2next.vpn.modules.connection.session

import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A network failure leaves the session intact. Only a change of login stops this tunnel. */
internal suspend fun monitorVpnSession(
    account: AccountAccess,
    owner: BackendSessionRef,
    disconnect: suspend () -> Unit
) = coroutineScope {
    val checks = launch {
        while (account.requestSession() === owner && !account.isOfflineMode()) {
            account.syncCurrentAccount(10_000L, owner)
            delay(60_000L)
        }
    }
    account.activeSession.first { it !== owner }
    checks.cancel()
    disconnect()
}
