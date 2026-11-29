package io.github.HanJason233.chimera.shared.model

import com.google.gson.annotations.SerializedName

data class BackendAppSettings(
    @SerializedName("websiteUrl")
    val websiteUrl: String = "",

    @SerializedName("feedbackEmail")
    val feedbackEmail: String = "",

    @SerializedName("feedbackUrl")
    val feedbackUrl: String = "",

    @SerializedName("githubUrl")
    val githubUrl: String = "",

    @SerializedName("telegramUrl")
    val telegramUrl: String = "",

    @SerializedName("latestAppVersion")
    val latestAppVersion: String = "",

    @SerializedName("appDownloadUrl")
    val appDownloadUrl: String = "",

    @SerializedName("registrationEnabled")
    val registrationEnabled: Boolean = true,

    @SerializedName("requireAdminRegistrationCode")
    val requireAdminRegistrationCode: Boolean = false,

)
