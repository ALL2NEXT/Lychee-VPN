package io.github.HanJason233.chimera.feature.subscription

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url

internal interface SubscriptionApi {
    @GET
    suspend fun getBackendConfig(@Url url: String): String

    @GET
    suspend fun getSubscription(
        @Url url: String,
        @Header("User-Agent") userAgent: String?
    ): Response<ResponseBody>
}
