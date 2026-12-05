package io.github.all2next.vpn.modules.subscription

import io.github.all2next.vpn.modules.account.api.AccountInfo
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class SubscriptionRequestDestination {
    OFFICIAL_BACKEND,
    THIRD_PARTY
}

/** 按最终请求 URL 的 origin 区分官方服务与第三方源，来源分组类型不参与判断。 */
internal fun subscriptionRequestDestination(
    url: String,
    backendUrl: String
): SubscriptionRequestDestination {
    val backend = backendUrl.toHttpUrlOrNull() ?: return SubscriptionRequestDestination.THIRD_PARTY
    val destination = url.toHttpUrlOrNull()
        ?: backend.resolve(url)
        ?: return SubscriptionRequestDestination.THIRD_PARTY
    return if (
        destination.scheme == backend.scheme &&
        destination.host == backend.host &&
        destination.port == backend.port
    ) {
        SubscriptionRequestDestination.OFFICIAL_BACKEND
    } else {
        SubscriptionRequestDestination.THIRD_PARTY
    }
}

internal fun backendClientUrl(
    backendUrl: String,
    deviceId: String,
    forceRefresh: Boolean = false
): String = "${backendUrl.trimEnd('/')}/api/client".toHttpUrl().newBuilder()
    .addQueryParameter("deviceId", deviceId)
    .apply { if (forceRefresh) addQueryParameter("refresh", "1") }
    .build().toString()

internal fun subscriptionRequestUrl(url: String, backendUrl: String, deviceId: String): String {
    val managedPrefix = "${backendUrl.trimEnd('/')}/api/subscription/"
    if (!url.startsWith(managedPrefix, ignoreCase = true)) return url
    return url.toHttpUrl().newBuilder()
        .setQueryParameter("deviceId", deviceId)
        .build().toString()
}

/** 旧版公共列表及其他后台、账号或权限状态的缓存不能作为当前账号的线路缓存。 */
internal fun subscriptionCacheScope(
    backendUrl: String,
    deviceId: String,
    account: AccountInfo?,
    appVersion: String
): String = listOf(
    backendUrl.trimEnd('/'), deviceId, account?.uid.orEmpty(), appVersion,
    account?.accountType.orEmpty(), account?.email.orEmpty(),
    account?.deviceBlocked.toString(), account?.vipActive.toString(), account?.vipExpiresAt.orEmpty()
).joinToString("\n")
