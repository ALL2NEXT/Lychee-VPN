package io.github.HanJason233.chimera.feature.security

import android.content.Context
import io.github.HanJason233.chimera.feature.account.data.AccountManager

internal suspend fun sendSecurityFindings(
    context: Context,
    codes: List<String>,
    timeoutMs: Long
): Result<Unit> = AccountManager(context).reportSecurityFindings(codes, timeoutMs)
