package io.github.HanJason233.chimera.feature.notification.data

import io.github.HanJason233.chimera.feature.notification.data.ClientNotificationFeed
import io.github.HanJason233.chimera.feature.notification.data.NotificationActionResponse
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url

internal interface NotificationApi {
    @GET
    suspend fun getClientNotifications(
        @Url url: String,
        @Query("deviceId") deviceId: String
    ): ClientNotificationFeed

    @POST
    suspend fun markClientNotificationRead(
        @Url url: String,
        @Query("deviceId") deviceId: String
    ): NotificationActionResponse
}
