package io.github.all2next.vpn.modules.notification.api

import com.google.gson.annotations.SerializedName

data class ClientNotification(
    @SerializedName("id")
    val id: Long,

    @SerializedName("title")
    val title: String,

    @SerializedName("body")
    val body: String,

    @SerializedName("level")
    val level: String = "info",

    @SerializedName("publishedAt")
    val publishedAt: String? = null,

    @SerializedName("isRead")
    val isRead: Boolean = false
)
