package io.github.HanJason233.chimera.feature.account.data.model

import com.google.gson.annotations.SerializedName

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

data class AccountInfo(
    @SerializedName("uid")
    val uid: String,

    @SerializedName("nickname")
    val nickname: String = "用户",

    @SerializedName("accountType")
    val accountType: String = "formal",

    @SerializedName("email")
    val email: String = "",

    @SerializedName("brand")
    val brand: String = "",

    @SerializedName("model")
    val model: String = "",

    @SerializedName("androidVersion")
    val androidVersion: String = "",

    @SerializedName("androidSdk")
    val androidSdk: Int = 0,

    @SerializedName("appVersion")
    val appVersion: String = "",

    @SerializedName("deviceBlocked")
    val deviceBlocked: Boolean = false,

    @SerializedName("vipActive")
    val vipActive: Boolean = false,

    @SerializedName("vipExpiresAt")
    val vipExpiresAt: String? = null,

    @SerializedName("traffic")
    val traffic: AccountTrafficInfo? = null
)

data class AccountTrafficInfo(
    @SerializedName("today")
    val today: AccountTrafficPeriod = AccountTrafficPeriod(),

    @SerializedName("month")
    val month: AccountTrafficPeriod = AccountTrafficPeriod(),

    @SerializedName("total")
    val total: AccountTrafficPeriod = AccountTrafficPeriod(),

    @SerializedName("lastReportAt")
    val lastReportAt: String? = null
)

data class AccountTrafficPeriod(
    @SerializedName("uploadBytes")
    val uploadBytes: Long = 0L,

    @SerializedName("downloadBytes")
    val downloadBytes: Long = 0L,

    @SerializedName("totalBytes")
    val totalBytes: Long = 0L
)

data class AccountProfileUpdateRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("nickname")
    val nickname: String
)

data class TrafficReportRequest(
    @SerializedName("deviceId")
    val deviceId: String,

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

data class TrafficReportResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("error")
    val error: String? = null
)

data class SecurityFindingReportRequest(
    @SerializedName("deviceId")
    val deviceId: String,

    @SerializedName("codes")
    val codes: List<String>
)
