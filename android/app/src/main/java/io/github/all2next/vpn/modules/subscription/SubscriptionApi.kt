package io.github.all2next.vpn.modules.subscription

import okhttp3.ResponseBody
import io.github.all2next.vpn.shared.model.BackendSessionRef
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface SubscriptionApi {
    @GET
    suspend fun getBackendConfig(
        @Url url: String,
        @Tag session: BackendSessionRef,
        @Query("securityStatus") securityStatus: String,
        @Query("securityCodes") securityCodes: String
    ): String

    @GET
    suspend fun getSubscription(
        @Url url: String,
        @Header("User-Agent") userAgent: String,
        @Tag session: BackendSessionRef?,
        @Query("securityStatus") securityStatus: String?,
        @Query("securityCodes") securityCodes: String?
    ): Response<ResponseBody>
}
