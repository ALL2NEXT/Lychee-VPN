package io.github.HanJason233.chimera.feature.settings.update

import com.google.gson.annotations.SerializedName

data class AppUpdateInfoResponse(
    @SerializedName("latestAppVersion")
    val latestAppVersion: String = "",

    @SerializedName("appDownloadUrl")
    val appDownloadUrl: String = ""
)

data class AppUpdateCheckResult(
    val currentVersion: String,
    val latestVersion: String,
    val downloadUrl: String,
    val updateAvailable: Boolean
)

/** 后台发布给客户端的单条应用内通知及当前账户的已读状态。 */
