package io.github.all2next.vpn.modules.account.api

import android.content.Context
import io.github.all2next.vpn.modules.account.data.AccountManager

/** Gives process-level tasks access to the same session as the activity. */
internal fun readAccountIdentity(context: Context): AccountAccess = AccountManager.get(context)
