package io.github.all2next.vpn.modules.account.data

import io.github.all2next.vpn.core.network.auth.BackendSessionOwner
import io.github.all2next.vpn.core.network.auth.EnrollmentProof
import io.github.all2next.vpn.modules.account.data.model.AccountActionRequest
import io.github.all2next.vpn.modules.account.data.model.AccountActionResponse
import io.github.all2next.vpn.modules.account.data.model.AccountDeviceProfile
import io.github.all2next.vpn.modules.account.data.model.AccountResponse
import io.github.all2next.vpn.modules.account.data.model.AccountSessionsResponse
import io.github.all2next.vpn.modules.account.data.model.ChallengeRequest
import io.github.all2next.vpn.modules.account.data.model.ChallengeResponse
import io.github.all2next.vpn.modules.account.data.model.EnrollmentRequest
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface AccountApi {
    @POST("api/auth/challenge")
    suspend fun challenge(@Body request: ChallengeRequest): Response<ChallengeResponse>

    @POST
    suspend fun enroll(
        @Url path: String,
        @Body request: EnrollmentRequest,
        @Tag proof: EnrollmentProof
    ): Response<AccountResponse>

    @POST("api/account/sync")
    suspend fun sync(@Body profile: AccountDeviceProfile, @Tag owner: BackendSessionOwner): Response<AccountResponse>

    @POST("api/account/activate-vip")
    suspend fun activateVip(@Body request: AccountActionRequest, @Tag owner: BackendSessionOwner): Response<AccountResponse>

    @POST("api/account/delete")
    suspend fun deleteAccount(@Body request: AccountActionRequest, @Tag owner: BackendSessionOwner): Response<AccountActionResponse>

    @PATCH("api/account/profile")
    suspend fun updateProfile(@Body request: AccountActionRequest, @Tag owner: BackendSessionOwner): Response<AccountResponse>

    @GET("api/auth/sessions")
    suspend fun sessions(@Tag owner: BackendSessionOwner): Response<AccountSessionsResponse>

    @DELETE("api/auth/sessions/{id}")
    suspend fun revoke(@Path("id") id: String, @Tag owner: BackendSessionOwner): Response<AccountActionResponse>

    @POST
    suspend fun authAction(
        @Url path: String,
        @Body request: AccountActionRequest,
        @Tag owner: BackendSessionOwner?
    ): Response<AccountActionResponse>
}
