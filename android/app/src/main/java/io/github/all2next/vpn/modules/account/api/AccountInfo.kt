package io.github.all2next.vpn.modules.account.api

import com.google.gson.annotations.SerializedName

data class AccountInfo(
    @SerializedName("uid")
    val uid: String,

    @SerializedName("nickname")
    val nickname: String = "用户",

    @SerializedName("accountType")
    val accountType: String = "formal",

    @SerializedName("email")
    val email: String = "",
    @SerializedName("emailVerified")
    val emailVerified: Boolean = false,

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
