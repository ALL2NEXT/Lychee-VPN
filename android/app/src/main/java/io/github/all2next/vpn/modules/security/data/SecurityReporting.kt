package io.github.all2next.vpn.modules.security.data

import android.content.Context
import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.network.security.SecurityReportRequestTag
import io.github.all2next.vpn.core.network.auth.BackendSessionOwner
import io.github.all2next.vpn.modules.account.api.readAccountIdentity
import kotlinx.coroutines.withTimeout
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Tag

internal suspend fun sendSecurityFindings(
    context: Context,
    codes: List<String>,
    timeoutMs: Long = 10000L
): Result<Unit> {
    val account = readAccountIdentity(context)
    if (account.isOfflineMode()) {
        return Result.failure(IllegalStateException("offline_mode_enabled"))
    }
    val current = account.currentAccount() ?: return Result.failure(IllegalStateException("account_not_synced"))
    val findings = codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)
    if (findings.isEmpty()) {
        return Result.failure(IllegalArgumentException("security_findings_empty"))
    }
    return runCatching {
        val response = withTimeout(timeoutMs.coerceIn(3000L, 30000L)) {
            NetworkClient.service(SecurityReportApi::class.java).reportSecurityFindings(
                SecurityFindingReportRequest(codes = findings),
                SecurityReportRequestTag,
                BackendSessionOwner(current.uid)
            )
        }
        if (!response.ok) throw IllegalStateException(response.error ?: "security_report_failed")
    }
}

private interface SecurityReportApi {
    @POST("api/account/security-report")
    suspend fun reportSecurityFindings(
        @Body request: SecurityFindingReportRequest,
        @Tag securityReportRequest: SecurityReportRequestTag,
        @Tag owner: BackendSessionOwner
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
