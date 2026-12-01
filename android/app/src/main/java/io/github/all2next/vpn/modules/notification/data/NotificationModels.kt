package io.github.all2next.vpn.modules.notification.data

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.modules.notification.api.ClientNotification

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
