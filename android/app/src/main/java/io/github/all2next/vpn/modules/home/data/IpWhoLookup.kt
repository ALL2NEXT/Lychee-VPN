package io.github.all2next.vpn.modules.home.data

import com.google.gson.JsonParser
import io.github.all2next.vpn.core.network.NetworkClient
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import io.github.all2next.vpn.shared.model.ExitIpTestTargets
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal data class IpMetadata(
    val country: String?,
    val asn: Long?,
    val organization: String?,
)

/** 首页按 IP 共享查询结果，失败时短暂缓存。 */
internal class IpWhoLookup(
    private val clock: () -> Long = System::nanoTime,
    private val fetch: suspend (InetAddress) -> IpMetadata? = { request(it) }
) {
    private data class CachedLookup(val result: IpMetadata?, val expires: Long)
    private val cache = object : LinkedHashMap<InetAddress, CachedLookup>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<InetAddress, CachedLookup>) = size > 1024
    }
    private val locks = Array(64) { Mutex() }

    suspend fun lookup(address: String): IpMetadata =
        parseNumericAddress(address)?.let { get(it) } ?: IpMetadata(null, null, null)

    suspend fun get(address: InetAddress): IpMetadata? {
        if (!canQueryRemote(address)) return null
        return locks[(address.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            synchronized(cache) { cache[address] }?.takeIf { it.expires > clock() }?.let { return@withLock it.result }
            val result = try {
                fetch(address)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val ttl = if (result == null) 30L else 3600L
            synchronized(cache) { cache[address] = CachedLookup(result, clock() + TimeUnit.SECONDS.toNanos(ttl)) }
            result
        }
    }

    companion object {
        private val client by lazy {
            NetworkClient.withUserAgent(OkHttpClient.Builder())
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .writeTimeout(4, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.SECONDS)
                .followRedirects(false)
                .build()
        }

        internal fun parse(address: InetAddress, body: String): IpMetadata? = runCatching {
            val json = JsonParser.parseString(body).asJsonObject
            if (json["success"]?.asBoolean != true) return null
            val ip = json["ip"]?.asString ?: return null
            if (parseNumericAddress(ip) != address) return null
            val country = json["country_code"]?.takeIf { it.isJsonPrimitive }?.asString
                ?.let(CountryCodeResolver::normalizeCountryCode)
            val connection = json["connection"]?.takeIf { it.isJsonObject }?.asJsonObject
            val number = connection?.get("asn")?.takeIf { it.isJsonPrimitive }?.asString
                ?.toLongOrNull()?.takeIf { it in 1L..0xffff_ffffL }
            val org = connection?.get("org")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 }
            IpMetadata(country, number, org).takeIf { country != null || number != null || org != null }
        }.getOrNull()

        private suspend fun request(address: InetAddress): IpMetadata? {
            val ip = address.hostAddress ?: return null
            val url = HttpUrl.Builder().scheme("https").host(ExitIpTestTargets.HOST).addPathSegment(ip).build()
            val call = client.newCall(Request.Builder().url(url).build())
            return suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
                    override fun onResponse(call: Call, response: Response) {
                        val data = runCatching {
                            response.use {
                                if (it.isSuccessful) parse(address, it.body?.string().orEmpty()) else null
                            }
                        }.getOrNull()
                        continuation.resume(data)
                    }
                })
            }
        }
    }
}
