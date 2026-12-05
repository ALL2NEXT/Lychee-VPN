package io.github.all2next.vpn.modules.settings.update

import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.settings.update.AppUpdateApi
import io.github.all2next.vpn.modules.settings.update.AppUpdateCheckResult
import io.github.all2next.vpn.shared.util.compareAppVersions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal suspend fun checkForAppUpdate(): Result<AppUpdateCheckResult> = withContext(Dispatchers.IO) {
    try {
        check(AppConfig.BACKEND_URL.isNotBlank()) { "backend_url_missing" }
        val response = withTimeout(20_000L) {
            NetworkClient.service(AppUpdateApi::class.java).getAppUpdateInfo(
                "${AppConfig.BACKEND_URL.trimEnd('/')}/api/app/update?clientVersion=${BuildConfig.VERSION_NAME}"
            )
        }
        val latestVersion = response.latestAppVersion.trim()
        val downloadUrl = response.appDownloadUrl.trim()
        check(latestVersion.isNotBlank() && downloadUrl.isNotBlank()) {
            "app_update_not_configured"
        }
        val comparison = compareAppVersions(latestVersion, BuildConfig.VERSION_NAME)
            ?: throw IllegalStateException("invalid_app_version")
        Result.success(
            AppUpdateCheckResult(
                currentVersion = BuildConfig.VERSION_NAME,
                latestVersion = latestVersion,
                downloadUrl = downloadUrl,
                updateAvailable = comparison > 0
            )
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
}
