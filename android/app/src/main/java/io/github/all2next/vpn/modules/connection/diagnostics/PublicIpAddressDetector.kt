package io.github.all2next.vpn.modules.connection.diagnostics

import android.net.Network
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.shared.model.ExitIpTestTargets.HOST
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.Socks5HttpProbe
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import io.github.all2next.vpn.core.network.NetworkClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal data class PublicIpAddressLookup(
    val ipv4Results: List<IpAddressProbeResult>,
    val ipv6Results: List<IpAddressProbeResult>,
    val timedOut: Boolean
)

internal suspend fun probeAddresses(
    settings: IpAddressTestSettings,
    query: suspend () -> IpAddressProbeResult?
): PublicIpAddressLookup {
    val reply = query()
    val address = reply?.address
    val v4 = if (settings.ipv4Enabled && address != null && ':' !in address) listOfNotNull(reply) else emptyList()
    val v6 = if (settings.ipv6Enabled && address != null && ':' in address) listOfNotNull(reply) else emptyList()
    return PublicIpAddressLookup(v4, v6, timedOut = reply == null)
}

internal fun probeAddressText(body: String): String? = runCatching {
    val json = JsonParser.parseString(body).asJsonObject
    json["ip"]?.asString?.takeIf { json["success"]?.asBoolean == true }
}.getOrNull()

internal object PublicIpAddressDetector {
    private const val URL = "https://$HOST/?fields=ip,success"

    private data class ParsedAddress(
        val display: String,
        val bytes: ByteArray
    )

    private val baseClient = NetworkClient.withUserAgent(OkHttpClient.Builder()).build()

    /** Direct probes use the DNS and sockets of the same non-VPN network. */
    suspend fun detect(
        settings: IpAddressTestSettings,
        socksEndpoint: LocalSocksEndpoint? = null,
        network: Network? = null
    ): PublicIpAddressLookup = withContext(Dispatchers.IO) {
        require((socksEndpoint == null) != (network == null))
        val normalized = settings.normalized()
        val timeoutSeconds = normalized.timeoutSeconds.toLong()
        val timeoutMs = timeoutSeconds * 1_000L
        val client = baseClient.newBuilder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .apply {
                if (network != null) {
                    socketFactory(network.socketFactory)
                    dns(object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
                    })
                    proxy(Proxy.NO_PROXY)
                }
            }
            .build()
        probeAddresses(normalized) {
            withTimeoutOrNull(timeoutMs) {
                queryAddress(socksEndpoint, client, timeoutMs)
            }
        }
    }

    private suspend fun queryAddress(
        endpoint: LocalSocksEndpoint?,
        client: OkHttpClient,
        timeoutMs: Long,
    ): IpAddressProbeResult {
        return try {
            val value = if (endpoint != null) {
                val response = Socks5HttpProbe.fetch(
                    endpoint = endpoint,
                    targetUrl = URL,
                    timeoutMs = timeoutMs,
                    followRedirects = false,
                    maxBodyBytes = 2_048
                )
                response.body.takeIf { response.statusCode == 200 }
            } else {
                val request = Request.Builder().url(URL).get().build()
                client.newCall(request).readAddress()
            }
            val parsed = value?.let(::probeAddressText)?.let(::parseAddress)
                ?: return IpAddressProbeResult(HOST, null)
            IpAddressProbeResult(
                HOST, parsed.display, InetAddress.getByAddress(parsed.bytes).hostAddress
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            IpAddressProbeResult(HOST, null)
        }
    }

    private suspend fun Call.readAddress(): String? = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val address = response.use {
                    if (it.isSuccessful) runCatching { it.body?.string() }.getOrNull() else null
                }
                continuation.resume(address)
            }
        })
    }

    /** 只接受数字地址，避免将探测响应当作主机名解析。 */
    private fun parseAddress(value: String): ParsedAddress? {
        if (':' in value) {
            if (!value.matches(Regex("[0-9a-fA-F:.]+"))) return null
            val address = runCatching { InetAddress.getByName(value) as? Inet6Address }.getOrNull()
                ?: return null
            return ParsedAddress(value, address.address)
        }

        val octets = value.split('.')
        if (octets.size != 4 || octets.any { octet ->
                octet.isEmpty() || octet.length > 3 || octet.toIntOrNull()?.let { it in 0..255 } != true
            }
        ) return null
        return ParsedAddress(value, ByteArray(4) { octets[it].toInt().toByte() })
    }
}
