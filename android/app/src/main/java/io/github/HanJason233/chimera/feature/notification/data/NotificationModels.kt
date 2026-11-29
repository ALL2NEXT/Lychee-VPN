package io.github.HanJason233.chimera.feature.notification.data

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

data class ClientNotificationFeed(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("items")
    val items: List<ClientNotification> = emptyList(),

    @SerializedName("unreadCount")
    val unreadCount: Int = 0,

    @SerializedName("error")
    val error: String? = null
)

data class NotificationActionResponse(
    @SerializedName("ok")
    val ok: Boolean = false,

    @SerializedName("error")
    val error: String? = null
)
