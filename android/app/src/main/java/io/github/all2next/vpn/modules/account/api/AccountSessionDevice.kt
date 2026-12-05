package io.github.all2next.vpn.modules.account.api

import com.google.gson.annotations.SerializedName

internal data class AccountSessionDevice(
    @SerializedName("id") val id: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("createdAt") val createdAt: String,
    @SerializedName("lastUsedAt") val lastUsedAt: String,
    @SerializedName("absoluteExpiresAt") val absoluteExpiresAt: String,
    @SerializedName("refreshExpiresAt") val refreshExpiresAt: String,
    @SerializedName("current") val current: Boolean
)
