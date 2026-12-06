package io.github.all2next.vpn.core.network.auth

import com.google.gson.JsonParser
import io.github.all2next.vpn.shared.model.BackendSessionRef
import java.io.IOException

internal interface BackendSessionAccess {
    fun accessToken(session: BackendSessionRef, rejectedToken: String? = null): String
    fun checkCurrent(session: BackendSessionRef)
    fun invalidate(session: BackendSessionRef, reason: String)
    fun backendChanged()
}

internal class BackendAuthException(val code: String) : IOException(code)

internal fun isTerminalAuthError(status: Int, code: String?): Boolean = when (status) {
    401 -> code in setOf("invalid_refresh_token", "refresh_token_expired", "session_expired", "session_revoked")
    403 -> code == "account_banned" || code == "device_banned"
    else -> false
}

internal fun backendErrorCode(body: String): String? = runCatching {
    JsonParser.parseString(body).asJsonObject.get("error").asString
        .takeIf { it.matches(Regex("[a-z][a-z_0-9]{0,63}")) }
}.getOrNull()
