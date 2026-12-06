package io.github.all2next.vpn.modules.notification.data

import io.github.all2next.vpn.shared.model.BackendSessionRef
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface NotificationApi {
    @GET("api/client/notifications")
    suspend fun getClientNotifications(@Tag session: BackendSessionRef): ClientNotificationFeed

    @POST
    suspend fun markClientNotificationRead(
        @Url url: String,
        @Tag session: BackendSessionRef
    ): NotificationActionResponse
}
