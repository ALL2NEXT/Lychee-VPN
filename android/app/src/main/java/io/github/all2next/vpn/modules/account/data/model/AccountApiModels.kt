package io.github.all2next.vpn.modules.account.data.model

import com.google.gson.annotations.SerializedName
import io.github.all2next.vpn.core.network.auth.BackendTokens
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountSessionDevice

internal class AccountDeviceProfile(
    @SerializedName("appVersion") val appVersion: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("androidSdk") val androidSdk: Int
)

internal class EnrollmentRequest(
    @SerializedName("deviceId") val deviceId: String,
    @SerializedName("email") val email: String,
    @SerializedName("password") val password: String,
    @SerializedName("challenge") val challenge: String,
    @SerializedName("appVersion") val appVersion: String,
    @SerializedName("brand") val brand: String,
    @SerializedName("model") val model: String,
    @SerializedName("androidVersion") val androidVersion: String,
    @SerializedName("androidSdk") val androidSdk: Int,
    @SerializedName("registrationCode") val registrationCode: String? = null,
    @SerializedName("emailCode") val emailCode: String? = null
)

internal class ChallengeRequest(
    @SerializedName("deviceId") val deviceId: String,
    @SerializedName("email") val email: String,
    @SerializedName("purpose") val purpose: String
)

internal class ChallengeResponse(@SerializedName("challenge") val challenge: String?)

internal class AccountResponse(
    @SerializedName("account") val account: AccountInfo? = null
) : BackendTokens()

internal class AccountActionResponse(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("error") val error: String? = null
)

internal class AccountActionRequest(
    @SerializedName("nickname") val nickname: String? = null,
    @SerializedName("password") val password: String? = null,
    @SerializedName("code") val code: String? = null,
    @SerializedName("email") val email: String? = null,
    @SerializedName("deviceId") val deviceId: String? = null,
    @SerializedName("purpose") val purpose: String? = null,
    @SerializedName("currentPassword") val currentPassword: String? = null,
    @SerializedName("newPassword") val newPassword: String? = null
)

internal class AccountSessionsResponse(
    @SerializedName("sessions") val sessions: List<AccountSessionDevice>,
    @SerializedName("emailVerified") val emailVerified: Boolean
)
