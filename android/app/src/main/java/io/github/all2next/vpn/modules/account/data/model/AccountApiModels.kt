package io.github.all2next.vpn.modules.account.data.model

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountDeviceInfo

data class AccountRegisterRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("appVersion")
    val appVersion: String,

    @SerializedName("brand")
    val brand: String,

    @SerializedName("model")
    val model: String,

    @SerializedName("androidVersion")
    val androidVersion: String,

    @SerializedName("androidSdk")
    val androidSdk: Int,

    @SerializedName("email")
    val email: String? = null,

    @SerializedName("password")
    val password: String? = null,

    @SerializedName("registrationCode")
    val registrationCode: String? = null
)

data class AccountRegisterResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("account")
    val account: AccountInfo? = null,

    @SerializedName("error")
    val error: String? = null
)

data class AccountLoginRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("email")
    val email: String,

    @SerializedName("password")
    val password: String,

    @SerializedName("appVersion")
    val appVersion: String,

    @SerializedName("brand")
    val brand: String,

    @SerializedName("model")
    val model: String,

    @SerializedName("androidVersion")
    val androidVersion: String,

    @SerializedName("androidSdk")
    val androidSdk: Int
)

data class AccountVipActivationRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("code")
    val code: String
)

data class AccountDeleteRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("uid")
    val uid: String,

    @SerializedName("password")
    val password: String = ""
)

data class AccountActionResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("error")
    val error: String? = null
)

data class AccountProfileUpdateRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("nickname")
    val nickname: String
)

data class AccountDevicesRequest(
    @SerializedName("deviceId")
    val deviceId: String
)

data class AccountDevicesResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("devices")
    val devices: List<AccountDeviceInfo> = emptyList(),

    @SerializedName("error")
    val error: String? = null
)
