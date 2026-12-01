package io.github.all2next.vpn.modules.account.api

import android.content.Context
import io.github.all2next.vpn.modules.account.data.AccountManager

/** Reads the persisted session for a task that can outlive the activity. */
internal fun readAccountIdentity(context: Context): AccountAccess = AccountManager(context)
