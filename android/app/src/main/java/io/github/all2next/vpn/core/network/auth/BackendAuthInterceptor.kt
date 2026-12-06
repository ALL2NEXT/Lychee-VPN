package io.github.all2next.vpn.core.network.auth

import io.github.all2next.vpn.core.network.transport.backendApiPath
import io.github.all2next.vpn.shared.model.BackendSessionRef
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

internal class BackendAuthInterceptor(
    private val base: HttpUrl,
    private val backendUrl: () -> String,
    private val sessions: () -> BackendSessionAccess?
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = backendApiPath(request.url, base)
        if (path == null || base != backendUrl().trimEnd('/').toHttpUrlOrNull()) {
            throw BackendAuthException("backend_changed")
        }
        val cleanRequest = request.newBuilder().removeHeader("Authorization").build()
        if ((request.method == "POST" && path in PUBLIC_POST_PATHS) ||
            (request.method == "GET" && path in PUBLIC_GET_PATHS)
        ) {
            return chain.proceed(cleanRequest)
        }
        if (path != "/api/client" && path != "/api/client/notifications" &&
            !path.startsWith("/api/client/notifications/") && !path.startsWith("/api/account/") &&
            !path.startsWith("/api/subscription/")
        ) throw BackendAuthException("invalid_backend_path")

        val store = sessions() ?: throw BackendAuthException("access_token_required")
        val session = request.tag(BackendSessionRef::class.java)
            ?: throw BackendAuthException("access_token_required")
        if (session.backendUrl != backendUrl().trimEnd('/')) throw BackendAuthException("backend_changed")

        fun send(token: String): Response {
            store.checkCurrent(session)
            val response = chain.proceed(cleanRequest.newBuilder().header("Authorization", "Bearer $token").build())
            try {
                store.checkCurrent(session)
                return response
            } catch (error: Exception) {
                response.close()
                throw error
            }
        }

        val token = store.accessToken(session)
        var response = send(token)
        var code = authError(response)
        if (response.code == 401 && (code == "invalid_access_token" || code == "access_token_expired")) {
            response.close()
            response = send(store.accessToken(session, rejectedToken = token))
            code = authError(response)
        }
        if (code != null && isTerminalAuthError(response.code, code)) store.invalidate(session, code)
        return response
    }

    private fun authError(response: Response): String? {
        if (response.code != 401 && response.code != 403) return null
        return runCatching { backendErrorCode(response.peekBody(4096).string()) }.getOrNull()
    }

    private companion object {
        val PUBLIC_POST_PATHS = setOf(
            "/api/account/login", "/api/account/login/complete", "/api/account/register", "/api/account/refresh"
        )
        val PUBLIC_GET_PATHS = setOf("/api/app/update", "/api/app/registration", "/api/app/proxy-packages")
    }
}
