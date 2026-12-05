package io.github.all2next.vpn.modules.account.data

import android.content.Context
import android.provider.Settings
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountTrafficInfo
import io.github.all2next.vpn.modules.account.api.AccountTrafficPeriod
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.UUID

internal class AccountPreferences(private val context: Context) {
    private val preferences = context.getSharedPreferences(
        "account_identity",
        Context.MODE_PRIVATE
    )

    /** 离线选择只保存在本机；开启后账户相关请求都会在本地拦截。 */
    fun isOfflineMode(): Boolean = preferences.getBoolean(OFFLINE_MODE_KEY, false)

    fun setOfflineMode(enabled: Boolean) {
        preferences.edit().putBoolean(OFFLINE_MODE_KEY, enabled).apply()
    }

    fun deviceKey(): String {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        val fallback = preferences.getString("install_id", null)
            ?: UUID.randomUUID().toString().also { preferences.edit().putString("install_id", it).apply() }
        // 该命名空间参与服务端设备 ID 派生，改动会让既有账户识别成新设备。
        val deviceId = androidId?.takeIf { it.isNotBlank() } ?: fallback
        return sha256("account-device:v1:$deviceId")
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    fun loadPersistedAccount(): AccountInfo? {
        val uid = preferences.getString(ACCOUNT_ID_KEY, null)?.takeIf { it.isNotBlank() } ?: return null
        val email = preferences.getString(ACCOUNT_EMAIL_KEY, "").orEmpty()
        // Clear the old unregistered identity without changing the device ID or offline setting.
        if (email.isBlank()) {
            clearAccount()
            return null
        }
        val storedType = preferences.getString(ACCOUNT_TYPE_KEY, "").orEmpty()
        val accountType = if (storedType == "banned") "banned" else "formal"
        val traffic = AccountTrafficInfo(
            today = loadTrafficPeriod(TRAFFIC_TODAY_PREFIX),
            month = loadTrafficPeriod(TRAFFIC_MONTH_PREFIX),
            total = loadTrafficPeriod(TRAFFIC_TOTAL_PREFIX),
            lastReportAt = preferences.getString(TRAFFIC_LAST_REPORT_AT_KEY, null)
                ?.takeIf { it.isNotBlank() }
        )
        val vipExpiresAt = preferences.getString(VIP_EXPIRES_AT_KEY, null)?.takeIf { it.isNotBlank() }
        return AccountInfo(
            uid = uid,
            nickname = preferences.getString(ACCOUNT_NICKNAME_KEY, null)
                ?.takeIf { it.isNotBlank() } ?: "用户",
            accountType = accountType,
            email = email,
            emailVerified = preferences.getBoolean("account_email_verified", false),
            brand = preferences.getString(ACCOUNT_BRAND_KEY, "").orEmpty(),
            model = preferences.getString(ACCOUNT_MODEL_KEY, "").orEmpty(),
            androidVersion = preferences.getString(ACCOUNT_ANDROID_VERSION_KEY, "").orEmpty(),
            androidSdk = preferences.getInt(ACCOUNT_ANDROID_SDK_KEY, 0),
            appVersion = preferences.getString(ACCOUNT_APP_VERSION_KEY, "").orEmpty(),
            deviceBlocked = preferences.getBoolean(ACCOUNT_DEVICE_BLOCKED_KEY, false),
            vipActive = vipExpiresAt?.let(::isVipExpiryActive) ?: false,
            vipExpiresAt = vipExpiresAt,
            traffic = traffic
        )
    }

    private fun loadTrafficPeriod(prefix: String) = AccountTrafficPeriod(
        uploadBytes = preferences.getLong("${prefix}_upload_bytes", 0L).coerceAtLeast(0L),
        downloadBytes = preferences.getLong("${prefix}_download_bytes", 0L).coerceAtLeast(0L),
        totalBytes = preferences.getLong("${prefix}_total_bytes", 0L).coerceAtLeast(0L)
    )

    fun storeAccount(normalized: AccountInfo, traffic: AccountTrafficInfo) {
        preferences.edit()
            .putString(ACCOUNT_ID_KEY, normalized.uid)
            .putString(ACCOUNT_NICKNAME_KEY, normalized.nickname)
            .putString(ACCOUNT_TYPE_KEY, normalized.accountType)
            .putString(ACCOUNT_EMAIL_KEY, normalized.email)
            .putBoolean("account_email_verified", normalized.emailVerified)
            .putString(ACCOUNT_BRAND_KEY, normalized.brand)
            .putString(ACCOUNT_MODEL_KEY, normalized.model)
            .putString(ACCOUNT_ANDROID_VERSION_KEY, normalized.androidVersion)
            .putInt(ACCOUNT_ANDROID_SDK_KEY, normalized.androidSdk)
            .putString(ACCOUNT_APP_VERSION_KEY, normalized.appVersion)
            .putBoolean(ACCOUNT_DEVICE_BLOCKED_KEY, normalized.deviceBlocked)
            .putBoolean(VIP_ACTIVE_KEY, normalized.vipActive)
            .putString(VIP_EXPIRES_AT_KEY, normalized.vipExpiresAt.orEmpty())
            .putTrafficPeriod(TRAFFIC_TODAY_PREFIX, traffic.today)
            .putTrafficPeriod(TRAFFIC_MONTH_PREFIX, traffic.month)
            .putTrafficPeriod(TRAFFIC_TOTAL_PREFIX, traffic.total)
            .putString(TRAFFIC_LAST_REPORT_AT_KEY, traffic.lastReportAt.orEmpty())
            .putBoolean(OFFLINE_MODE_KEY, false)
            .apply()
    }

    private fun isVipExpiryActive(value: String): Boolean = runCatching {
        OffsetDateTime.parse(value).toInstant().toEpochMilli() > System.currentTimeMillis()
    }.getOrDefault(false)

    private fun android.content.SharedPreferences.Editor.putTrafficPeriod(
        prefix: String,
        traffic: AccountTrafficPeriod
    ) = apply {
        putLong("${prefix}_upload_bytes", traffic.uploadBytes.coerceAtLeast(0L))
        putLong("${prefix}_download_bytes", traffic.downloadBytes.coerceAtLeast(0L))
        putLong("${prefix}_total_bytes", traffic.totalBytes.coerceAtLeast(0L))
    }

    fun clearAccount() {
        val editor = preferences.edit()
        preferences.all.keys.filter { key ->
            key.startsWith("account_") || key.startsWith("vip_") || key.startsWith("traffic_")
        }.forEach(editor::remove)
        editor.apply()
    }

    private companion object {
        const val ACCOUNT_ID_KEY = "account_id"
        const val OFFLINE_MODE_KEY = "offline_mode_enabled"
        const val ACCOUNT_NICKNAME_KEY = "account_nickname"
        const val ACCOUNT_TYPE_KEY = "account_type"
        const val ACCOUNT_EMAIL_KEY = "account_email"
        const val ACCOUNT_BRAND_KEY = "account_brand"
        const val ACCOUNT_MODEL_KEY = "account_model"
        const val ACCOUNT_ANDROID_VERSION_KEY = "account_android_version"
        const val ACCOUNT_ANDROID_SDK_KEY = "account_android_sdk"
        const val ACCOUNT_APP_VERSION_KEY = "account_app_version"
        const val ACCOUNT_DEVICE_BLOCKED_KEY = "account_device_blocked"
        const val VIP_ACTIVE_KEY = "vip_active"
        const val VIP_EXPIRES_AT_KEY = "vip_expires_at"
        const val TRAFFIC_TODAY_PREFIX = "traffic_today"
        const val TRAFFIC_MONTH_PREFIX = "traffic_month"
        const val TRAFFIC_TOTAL_PREFIX = "traffic_total"
        const val TRAFFIC_LAST_REPORT_AT_KEY = "traffic_last_report_at"
    }
}
