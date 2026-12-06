package io.github.all2next.vpn.modules.connection.traffic

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.shared.model.BackendSessionRef
import kotlinx.coroutines.withTimeout
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Tag

internal suspend fun reportTraffic(
    session: BackendSessionRef,
    sessionId: String,
    subscriptionGroupName: String,
    startedAt: Long,
    endedAt: Long,
    uploadBytes: Long,
    downloadBytes: Long,
    timeoutMs: Long = 10000L
): Result<TrafficReportResponse> {
    return runCatching {
        val response = withTimeout(timeoutMs.coerceIn(5000L, 30000L)) {
            NetworkClient.service(TrafficReportApi::class.java).reportTraffic(
                session,
                TrafficReportRequest(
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
    @POST("api/account/report")
    suspend fun reportTraffic(
        @Tag session: BackendSessionRef,
        @Body request: TrafficReportRequest
    ): TrafficReportResponse
}

private data class TrafficReportRequest(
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
