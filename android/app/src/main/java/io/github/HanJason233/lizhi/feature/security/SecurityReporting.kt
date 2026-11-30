package io.github.HanJason233.lizhi.feature.security

import android.content.Context
import io.github.HanJason233.lizhi.feature.account.data.AccountManager

internal suspend fun sendSecurityFindings(
    context: Context,
    codes: List<String>,
    timeoutMs: Long
): Result<Unit> = AccountManager(context).reportSecurityFindings(codes, timeoutMs)
