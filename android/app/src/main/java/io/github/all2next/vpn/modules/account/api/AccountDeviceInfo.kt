package io.github.all2next.vpn.modules.account.api

import com.google.gson.annotations.SerializedName

data class AccountDeviceInfo(
    @SerializedName("id")
    val id: Long = 0L,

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
    val isCurrentDevice: Boolean = false,

    @SerializedName("loginAt")
    val loginAt: String = "",

    @SerializedName("lastActiveAt")
    val lastActiveAt: String = ""
)

data class AccountDeviceQuota(
    @SerializedName("enabled") val enabled: Boolean = true,
    @SerializedName("currentDevices") val currentDevices: Int = 0,
    @SerializedName("maxDevices") val maxDevices: Int? = null,
    @SerializedName("requiredSignOutCount") val requiredSignOutCount: Int = 0
)

data class AccountLoginChallenge(
    val challengeToken: String,
    val expiresAt: String,
    val quota: AccountDeviceQuota,
    val devices: List<AccountDeviceInfo>
)

data class AccountDevicesState(
    val accountUid: String? = null,
    val devices: List<AccountDeviceInfo> = emptyList(),
    val quota: AccountDeviceQuota? = null,
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val error: AccountDevicesError? = null,
    val isLoaded: Boolean = false
)

enum class AccountDevicesError {
    TIMEOUT,
    NETWORK,
    SESSION_REQUIRED,
    ACCESS_DENIED,
    INVALID_RESPONSE,
    CURRENT_DEVICE_MISSING,
    REQUEST_FAILED
}
