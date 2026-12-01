package io.github.all2next.vpn.modules.connection.traffic

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.account.api.AccountAccess
import kotlinx.coroutines.withTimeout
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Url

internal suspend fun reportTraffic(
    account: AccountAccess,
    sessionId: String,
    subscriptionGroupName: String,
    startedAt: Long,
    endedAt: Long,
    uploadBytes: Long,
    downloadBytes: Long,
    timeoutMs: Long = 10000L
): Result<TrafficReportResponse> {
    if (account.isOfflineMode()) {
        return Result.failure(IllegalStateException("offline_mode_enabled"))
    }
    val registered = account.currentAccount()
        ?: return Result.failure(IllegalStateException("account_not_registered"))
    if (registered.accountType == "banned") {
        return Result.failure(IllegalStateException("account_banned"))
    }
    return runCatching {
        val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
            NetworkClient.service(TrafficReportApi::class.java).reportTraffic(
                AppConfig.BACKEND_URL.trimEnd('/') + "/api/account/report",
                TrafficReportRequest(
                    deviceId = account.accountId(),
                    sessionId = sessionId,
                    subscriptionGroupName = subscriptionGroupName.trim(),
                    startedAt = startedAt,
                    endedAt = endedAt,
                    uploadBytes = uploadBytes.coerceAtLeast(0L),
                    downloadBytes = downloadBytes.coerceAtLeast(0L)
                )
            )
        }
        if (!response.ok) throw IllegalStateException(response.error ?: "traffic_report_failed")
        response
    }
}

private interface TrafficReportApi {
    @POST
    suspend fun reportTraffic(
        @Url url: String,
        @Body request: TrafficReportRequest
    ): TrafficReportResponse
}

private data class TrafficReportRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("sessionId")
    val sessionId: String,

    @SerializedName("subscriptionGroupName")
    val subscriptionGroupName: String,

    @SerializedName("startedAt")
    val startedAt: Long,

    @SerializedName("endedAt")
    val endedAt: Long,

    @SerializedName("uploadBytes")
    val uploadBytes: Long,

    @SerializedName("downloadBytes")
    val downloadBytes: Long
)

internal data class TrafficReportResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("error")
    val error: String? = null
)
