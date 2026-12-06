package io.github.all2next.vpn.modules.account.data.model

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo
import io.github.all2next.vpn.modules.account.api.AccountInfo

internal class AccountCredentialsRequest(
    @SerializedName("deviceId") val deviceId: String,
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
    @SerializedName("appVersion") val appVersion: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("androidSdk") val androidSdk: Int,
    @SerializedName("registrationCode") val registrationCode: String? = null
)

internal class AccountSyncRequest(
    @SerializedName("appVersion") val appVersion: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("androidSdk") val androidSdk: Int
)

internal class AccountLoginResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("account") val account: AccountInfo? = null,
    @SerializedName("session") val session: SessionTokens? = null
)

internal class SessionRefreshRequest(@SerializedName("refreshToken") val refreshToken: String)

internal class SessionRefreshResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("session") val session: SessionTokens? = null
)

internal class SessionTokens(
    @SerializedName("accessToken") val accessToken: String? = null,
    @SerializedName("refreshToken") val refreshToken: String? = null,
    @SerializedName("tokenType") val tokenType: String? = null,
    @SerializedName("expiresIn") val expiresIn: Long = 0,
    @SerializedName("refreshExpiresAt") val refreshExpiresAt: String? = null,
    @SerializedName("absoluteExpiresAt") val absoluteExpiresAt: String? = null
)

internal class AccountResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("account") val account: AccountInfo? = null
)

internal class AccountVipActivationRequest(@SerializedName("code") val code: String)
internal class AccountDeleteRequest(@SerializedName("password") val password: String)
internal class AccountProfileUpdateRequest(@SerializedName("nickname") val nickname: String)
internal class AccountActionResponse(@SerializedName("ok") val ok: Boolean = false)

internal class AccountDevicesResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("devices") val devices: List<AccountDeviceInfo> = emptyList()
)
