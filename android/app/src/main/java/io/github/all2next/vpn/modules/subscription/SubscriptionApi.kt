package io.github.all2next.vpn.modules.subscription

import io.github.all2next.vpn.core.network.auth.BackendSessionOwner
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface SubscriptionApi {
    @GET
    suspend fun getBackendConfig(@Url url: String, @Tag owner: BackendSessionOwner): String

    @GET
    suspend fun getSubscription(
        @Url url: String,
        @Header("User-Agent") userAgent: String,
        @Tag owner: BackendSessionOwner? = null
    ): Response<ResponseBody>
}
