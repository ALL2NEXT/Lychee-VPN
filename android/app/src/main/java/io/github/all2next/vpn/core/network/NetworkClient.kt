package io.github.all2next.vpn.core.network

import com.google.gson.GsonBuilder
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.network.auth.BackendAuthInterceptor
import io.github.all2next.vpn.core.network.auth.BackendSessionAccess
import io.github.all2next.vpn.core.network.security.SecurityNetworkPolicy
import io.github.all2next.vpn.core.network.transport.BackendTransportInterceptor
import io.github.all2next.vpn.core.network.transport.TransportDestinationGuard
import java.lang.reflect.Type
import java.util.concurrent.TimeUnit

object NetworkClient {
    @Volatile private var sessions: BackendSessionAccess? = null

    internal fun installSessions(sessionAccess: BackendSessionAccess) {
        sessions = sessionAccess
    }

    fun withUserAgent(
        builder: OkHttpClient.Builder,
        backendUrl: () -> String = { AppConfig.BACKEND_URL }
    ): OkHttpClient.Builder {
        val configuredBuilder = SecurityNetworkPolicy.configure(builder)
        return configuredBuilder.addInterceptor { chain ->
            val originalRequest = chain.request()
            val request = if (originalRequest.header("User-Agent").isNullOrBlank()) {
                originalRequest.newBuilder()
                    .header("User-Agent", AppConfig.HTTP_USER_AGENT)
                    .build()
            } else {
                originalRequest
            }
            chain.proceed(request)
        }.addInterceptor(BackendTransportInterceptor(backendUrl))
            .addNetworkInterceptor(TransportDestinationGuard(backendUrl))
    }
    
    private val gson = GsonBuilder()
        .setLenient()
        .create()

    // 订阅响应的字符串转换器
    private val stringConverterFactory = object : Converter.Factory() {
        override fun responseBodyConverter(
            type: Type,
            annotations: Array<out Annotation>,
            retrofit: Retrofit
        ): Converter<ResponseBody, *>? {
            return if (type == String::class.java) {
                Converter<ResponseBody, String> { it.string() }
            } else {
                null
            }
        }
    }
    
    @Volatile
    private var retrofitInstance: Retrofit = createBackendRetrofit(AppConfig.BACKEND_URL)

    private val externalClient by lazy { configureTimeouts(withUserAgent(OkHttpClient.Builder())).build() }

    internal fun <T> service(api: Class<T>): T = retrofitInstance.create(api)
    internal fun <T> externalService(api: Class<T>): T = retrofitInstance.newBuilder().client(externalClient).build().create(api)

    /** 后端地址切换后重建 Retrofit，后续请求将使用新地址。 */
    fun reloadBackend() {
        sessions?.backendChanged()
        retrofitInstance = createBackendRetrofit(AppConfig.BACKEND_URL)
    }

    private fun createBackendRetrofit(baseUrl: String): Retrofit {
        val builder = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addInterceptor(BackendAuthInterceptor(baseUrl.toHttpUrl(), { AppConfig.BACKEND_URL }) { sessions })
        return createRetrofit(baseUrl, withUserAgent(builder) { baseUrl })
    }

    private fun createRetrofit(baseUrl: String, builder: OkHttpClient.Builder): Retrofit {
        return Retrofit.Builder()
            .baseUrl("${baseUrl.trimEnd('/')}/")
            .client(configureTimeouts(builder).build())
            .addConverterFactory(stringConverterFactory)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    private fun configureTimeouts(builder: OkHttpClient.Builder) = builder
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
}
