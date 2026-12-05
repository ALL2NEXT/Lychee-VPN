package io.github.all2next.vpn.core.network.auth

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.github.all2next.vpn.core.network.security.SecurityReportRequestTag
import io.github.all2next.vpn.core.network.transport.isBackendApi
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import java.io.IOException

internal class BackendAuthInterceptor(
    private val backendUrl: () -> String,
    private val sessions: () -> BackendSessions?,
    private val sign: (Boolean, (JsonObject) -> String) -> Pair<String, ByteArray>
) : Interceptor {
    private val gson = Gson()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val base = backendUrl().toHttpUrl()
        if (!isBackendApi(request.url, base)) return chain.proceed(request)

        val prefix = base.encodedPath.trimEnd('/')
        val path = request.url.encodedPath.removePrefix(prefix)
        val unsigned = request.newBuilder().removeHeader("Authorization").removeHeader("DPoP").build()
        if (path in ANONYMOUS) return chain.proceed(unsigned)
        if (path == "/api/account/login" || path == "/api/account/register") {
            val challenge = request.tag(EnrollmentProof::class.java)?.challenge ?: throw IOException("challenge_required")
            return chain.proceed(signed(unsigned, path, challenge = challenge))
        }
        if (!(path == "/api/client" || path.startsWith("/api/client/") || path.startsWith("/api/account/") ||
                path.startsWith("/api/subscription/") || path.startsWith("/api/auth/"))) return chain.proceed(unsigned)

        val store = sessions() ?: throw IOException("session_required")
        val scope = base.toString().trimEnd('/')
        val owner = request.tag(BackendSessionOwner::class.java)
        val renew: (SessionCredentials) -> BackendTokens = { refresh(chain, base, prefix, request, it) }
        val credentials = store.access(scope, owner, rotate = renew)
        val response = proceedWithSession(chain, unsigned, path, credentials, store)
        if (response.code != 401 || response.header("WWW-Authenticate") != "DPoP error=\"invalid_token\"") return response
        response.close()
        val replacement = store.access(scope, owner, rejected = credentials, rotate = renew)
        return proceedWithSession(chain, unsigned, path, replacement, store)
    }

    private fun proceedWithSession(
        chain: Interceptor.Chain, request: Request, path: String, credentials: SessionCredentials, store: BackendSessions
    ): Response {
        val authorized = request.newBuilder().header("Authorization", "DPoP ${credentials.accessToken}").build()
        val proof = try {
            signed(authorized, path, token = credentials.accessToken)
        } catch (error: SigningKeyUnavailable) {
            store.clear(credentials.identity)
            throw error
        }
        return chain.proceed(proof)
    }

    private fun refresh(
        chain: Interceptor.Chain, base: HttpUrl, prefix: String, source: Request, session: SessionCredentials
    ): BackendTokens {
        val path = "/api/auth/refresh"
        val body = JsonObject().apply { addProperty("refreshToken", session.refreshToken) }.toString()
        val request = Request.Builder().url(base.newBuilder().encodedPath(prefix + path).query(null).build())
            .header("User-Agent", source.header("User-Agent").orEmpty())
            .tag(SecurityReportRequestTag::class.java, source.tag(SecurityReportRequestTag::class.java))
            .post(body.toRequestBody(JSON))
            .build()
        return chain.proceed(signed(request, path, token = session.refreshToken)).use { response ->
            if (response.code == 401) throw IOException("session_expired")
            if (!response.isSuccessful) throw IOException("session_refresh_failed")
            try {
                gson.fromJson(response.body?.string(), BackendTokens::class.java) ?: throw IOException("invalid_token_response")
            } catch (error: RuntimeException) {
                throw IOException("invalid_token_response", error)
            }
        }
    }

    private fun signed(request: Request, path: String, token: String? = null, challenge: String? = null): Request {
        val originalBody = request.body
        if (originalBody != null &&
            (originalBody.isOneShot() || originalBody.isDuplex() || originalBody.contentLength() > MAX_BODY_BYTES)
        ) throw IOException("unsupported_signed_request")
        val bytes = Buffer().apply { originalBody?.writeTo(this) }.readByteString()
        if (bytes.size > MAX_BODY_BYTES) throw IOException("unsupported_signed_request")
        val proof = deviceProof(request, path, bytes.sha256().base64Url().trimEnd('='), token, challenge, sign)
        return request.newBuilder()
            .method(request.method, originalBody?.let { bytes.toRequestBody(it.contentType()) })
            .header("DPoP", proof)
            .build()
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        const val MAX_BODY_BYTES = 1024 * 1024
        val ANONYMOUS = setOf(
            "/api/auth/challenge", "/api/auth/email/send-code", "/api/auth/password/reset",
            "/api/app/proxy-packages", "/api/app/update"
        )
    }
}
