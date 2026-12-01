package io.github.all2next.vpn.modules.routing.inbound.data

import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private const val PROXY_APP_LIST_PATH = "/api/app/proxy-packages"
private val httpClient = NetworkClient.withUserAgent(OkHttpClient.Builder())
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.SECONDS)
    .build()

internal suspend fun downloadProxyAppList(): String = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url("${AppConfig.BACKEND_URL.trimEnd('/')}$PROXY_APP_LIST_PATH")
        .header("Accept", "text/plain")
        .build()
    httpClient.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "Proxy app list request failed: ${response.code}" }
        response.body?.string().orEmpty().also {
            check(it.isNotBlank()) { "Proxy app list is empty" }
        }
    }
}
