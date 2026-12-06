package io.github.all2next.vpn.modules.security.data

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.network.security.SecurityReportRequestTag
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.withTimeout
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Tag

internal suspend fun sendSecurityFindings(
    session: BackendSessionRef,
    codes: List<String>,
    timeoutMs: Long = 10000L
): Result<Unit> {
    val findings = codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)
    if (findings.isEmpty()) {
        return Result.failure(IllegalArgumentException("security_findings_empty"))
    }
    return runCatching {
        val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
            NetworkClient.service(SecurityReportApi::class.java).reportSecurityFindings(
                session,
                SecurityFindingReportRequest(codes = findings),
                SecurityReportRequestTag
            )
        }
        if (!response.ok) throw IllegalStateException(response.error ?: "security_report_failed")
    }
}

private interface SecurityReportApi {
    @POST("api/account/security-report")
    suspend fun reportSecurityFindings(
        @Tag session: BackendSessionRef,
        @Body request: SecurityFindingReportRequest,
        @Tag securityReportRequest: SecurityReportRequestTag
    ): SecurityReportResponse
}

private data class SecurityReportResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("error") val error: String? = null
)

private data class SecurityFindingReportRequest(
    @SerializedName("codes")
    val codes: List<String>
)
