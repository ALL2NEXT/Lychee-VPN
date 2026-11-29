package io.github.HanJason233.chimera.feature.account.data

import io.github.HanJason233.chimera.feature.account.data.model.AccountActionResponse
import io.github.HanJason233.chimera.feature.account.data.model.AccountDeleteRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountLoginRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountProfileUpdateRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountRegisterRequest
import io.github.HanJason233.chimera.feature.account.data.model.AccountRegisterResponse
import io.github.HanJason233.chimera.feature.account.data.model.AccountVipActivationRequest
import io.github.HanJason233.chimera.feature.account.data.model.SecurityFindingReportRequest
import io.github.HanJason233.chimera.feature.account.data.model.TrafficReportRequest
import io.github.HanJason233.chimera.feature.account.data.model.TrafficReportResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Tag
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
    suspend fun reportTraffic(
        @Url url: String,
        @Body request: TrafficReportRequest
    ): TrafficReportResponse

    @POST
    suspend fun reportSecurityFindings(
        @Url url: String,
        @Body request: SecurityFindingReportRequest,
        @Tag securityReportRequest: io.github.HanJason233.chimera.core.network.security.SecurityReportRequestTag
    ): AccountActionResponse
}
