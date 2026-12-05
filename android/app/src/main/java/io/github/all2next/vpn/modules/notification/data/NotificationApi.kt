package io.github.all2next.vpn.modules.notification.data

import io.github.all2next.vpn.core.network.auth.BackendSessionOwner
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Tag
import retrofit2.http.Url

internal interface NotificationApi {
    @GET("api/client/notifications")
    suspend fun getClientNotifications(
        @Tag owner: BackendSessionOwner
    ): ClientNotificationFeed

    @POST
    suspend fun markClientNotificationRead(
        @Url url: String,
        @Tag owner: BackendSessionOwner
    ): NotificationActionResponse
}
