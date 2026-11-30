package io.github.all2next.vpn.feature.security

import android.content.Context
import io.github.all2next.vpn.feature.account.data.AccountManager

internal suspend fun sendSecurityFindings(
    context: Context,
    codes: List<String>,
    timeoutMs: Long
): Result<Unit> = AccountManager(context).reportSecurityFindings(codes, timeoutMs)
