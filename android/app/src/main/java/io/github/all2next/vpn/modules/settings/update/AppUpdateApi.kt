package io.github.all2next.vpn.modules.settings.update

import io.github.all2next.vpn.modules.settings.update.AppUpdateInfoResponse
import retrofit2.http.GET
import retrofit2.http.Url

internal interface AppUpdateApi {
    @GET
    suspend fun getAppUpdateInfo(@Url url: String): AppUpdateInfoResponse
}
