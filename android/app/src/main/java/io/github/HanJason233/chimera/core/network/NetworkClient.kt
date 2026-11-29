package io.github.HanJason233.chimera.core.network

import com.google.gson.GsonBuilder
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import io.github.HanJason233.chimera.core.platform.configuration.AppConfig
import io.github.HanJason233.chimera.core.network.security.SecurityNetworkPolicy
import io.github.HanJason233.chimera.core.network.transport.BackendTransportInterceptor
import io.github.HanJason233.chimera.core.network.transport.TransportDestinationGuard
import java.lang.reflect.Type
import java.util.concurrent.TimeUnit

object NetworkClient {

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
    private var retrofitInstance: Retrofit = createRetrofit(AppConfig.BACKEND_URL)

    internal fun <T> service(api: Class<T>): T = retrofitInstance.create(api)

    /** 后端地址切换后重建 Retrofit，后续请求将使用新地址。 */
    fun reloadBackend() {
        retrofitInstance = createRetrofit(AppConfig.BACKEND_URL)
    }

    private fun createRetrofit(baseUrl: String): Retrofit {
        // Keep the origin bound to this service while older requests finish during a backend switch.
        val client = withUserAgent(OkHttpClient.Builder(), { baseUrl })
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
        return Retrofit.Builder()
            .baseUrl("${baseUrl.trimEnd('/')}/")
            .client(client)
            .addConverterFactory(stringConverterFactory)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }
}
