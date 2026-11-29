package io.github.HanJason233.chimera.feature.settings.update

import io.github.HanJason233.chimera.feature.settings.update.AppUpdateInfoResponse
import retrofit2.http.GET
import retrofit2.http.Url

internal interface AppUpdateApi {
    @GET
    suspend fun getAppUpdateInfo(@Url url: String): AppUpdateInfoResponse
}
