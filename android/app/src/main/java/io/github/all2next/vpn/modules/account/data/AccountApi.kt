package io.github.all2next.vpn.modules.account.data

import io.github.all2next.vpn.modules.account.data.model.AccountActionResponse
import io.github.all2next.vpn.modules.account.data.model.AccountDeleteRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesRequest
import io.github.all2next.vpn.modules.account.data.model.AccountDevicesResponse
import io.github.all2next.vpn.modules.account.data.model.AccountLoginRequest
import io.github.all2next.vpn.modules.account.data.model.AccountProfileUpdateRequest
import io.github.all2next.vpn.modules.account.data.model.AccountRegisterRequest
import io.github.all2next.vpn.modules.account.data.model.AccountRegisterResponse
import io.github.all2next.vpn.modules.account.data.model.AccountVipActivationRequest
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Url

internal interface AccountApi {
    @POST
    suspend fun registerAccount(
        @Url url: String,
        @Body request: AccountRegisterRequest
    ): Response<AccountRegisterResponse>

    @POST
    suspend fun loginAccount(
        @Url url: String,
        @Body request: AccountLoginRequest
    ): Response<AccountRegisterResponse>

    @POST
    suspend fun activateVip(
        @Url url: String,
        @Body request: AccountVipActivationRequest
    ): Response<AccountRegisterResponse>

    @POST
    suspend fun deleteAccount(
        @Url url: String,
        @Body request: AccountDeleteRequest
    ): AccountActionResponse

    @PATCH
    suspend fun updateAccountProfile(
        @Url url: String,
        @Body request: AccountProfileUpdateRequest
    ): AccountRegisterResponse

    @POST
    suspend fun getAccountDevices(
        @Url url: String,
        @Body request: AccountDevicesRequest
    ): Response<AccountDevicesResponse>
}
