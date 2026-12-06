package io.github.all2next.vpn.modules.account.data

import io.github.all2next.vpn.core.network.security.SecurityReportRequestTag
import io.github.all2next.vpn.modules.account.data.model.AccountActionResponse
import io.github.all2next.vpn.modules.account.data.model.AccountCredentialsRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDeleteRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesResponse
import io.github.all2next.vpn.modules.account.data.model.AccountDeviceRevokeRequest
import io.github.all2next.vpn.modules.account.data.model.AccountLoginResponse
import io.github.all2next.vpn.modules.account.data.model.LoginDeviceSelectionRequest
import io.github.all2next.vpn.modules.account.data.model.AccountProfileUpdateRequest
import io.github.all2next.vpn.modules.account.data.model.AccountResponse
import io.github.all2next.vpn.modules.account.data.model.AccountSyncRequest
import io.github.all2next.vpn.modules.account.data.model.AccountVipActivationRequest
import io.github.all2next.vpn.modules.account.data.model.SessionRefreshRequest
import io.github.all2next.vpn.modules.account.data.model.SessionRefreshResponse
import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.shared.model.BackendSessionRef
import retrofit2.Call
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface AccountApi {
    @POST
    suspend fun issueSession(@Url url: String, @Body request: AccountCredentialsRequest): Response<AccountLoginResponse>

    @POST
    suspend fun completeLoginChallenge(
        @Url url: String,
        @Body request: LoginDeviceSelectionRequest
    ): Response<AccountLoginResponse>

    @POST
    fun refreshSession(
        @Url url: String,
        @Body request: SessionRefreshRequest,
        @Tag reportGuard: SecurityReportRequestTag
    ): Call<SessionRefreshResponse>

    @POST("api/account/sync")
    suspend fun syncAccount(@Tag session: BackendSessionRef, @Body request: AccountSyncRequest): Response<AccountResponse>

    @POST("api/account/activate-vip")
    suspend fun activateVip(
        @Tag session: BackendSessionRef, @Body request: AccountVipActivationRequest
    ): Response<AccountResponse>

    @POST("api/account/delete")
    suspend fun deleteAccount(
        @Tag session: BackendSessionRef, @Body request: AccountDeleteRequest
    ): Response<AccountActionResponse>

    @PATCH("api/account/profile")
    suspend fun updateAccountProfile(
        @Tag session: BackendSessionRef, @Body request: AccountProfileUpdateRequest
    ): Response<AccountResponse>

    @POST("api/account/devices")
    suspend fun getAccountDevices(@Tag session: BackendSessionRef): Response<AccountDevicesResponse>

    @POST("api/account/devices/revoke")
    suspend fun revokeAccountDevice(
        @Tag session: BackendSessionRef,
        @Body request: AccountDeviceRevokeRequest
    ): Response<AccountActionResponse>

    @POST("api/account/devices/revoke-others")
    suspend fun revokeOtherAccountDevices(@Tag session: BackendSessionRef): Response<AccountActionResponse>

    @POST("api/account/logout")
    suspend fun logout(@Tag session: BackendSessionRef): Response<AccountActionResponse>

    @GET("api/app/registration")
    suspend fun registrationSettings(): BackendAppSettings
}
