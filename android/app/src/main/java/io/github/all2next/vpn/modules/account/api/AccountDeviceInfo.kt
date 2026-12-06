package io.github.all2next.vpn.modules.account.api

import com.google.gson.annotations.SerializedName

data class AccountDeviceInfo(
    @SerializedName("id")
    val id: Long,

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

    @SerializedName("lastSeenAt")
    val lastSeenAt: String = "",

    @SerializedName("isCurrentDevice")
    val isCurrentDevice: Boolean = false
)

data class AccountDevicesState(
    val accountUid: String? = null,
    val devices: List<AccountDeviceInfo> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val isLoaded: Boolean = false
)
