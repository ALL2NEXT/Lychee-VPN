package io.github.all2next.vpn.modules.connection.diagnostics

import android.net.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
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

/** null 响应表示超时；普通失败的探针返回空地址。 */
internal suspend fun firstAddress(
    sources: List<IpAddressProbeSource>,
    query: suspend (IpAddressProbeSource) -> IpAddressProbeResult?
): Pair<IpAddressProbeResult?, Boolean> {
    var timedOut = false
    for (source in sources) {
        val result = query(source)
        if (result == null) timedOut = true
        else if (result.address != null) return result to false
    }
    return null to timedOut
}

/** IPv4、IPv6 并行检测，每个地址族按配置顺序尝试探针。 */
internal object PublicIpAddressDetector {
    private data class ProbeEndpoint(
        val source: IpAddressProbeSource,
        val url: String,
        val isIpv6: Boolean
    )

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
    ): PublicIpAddressLookup = coroutineScope {
        require((socksEndpoint == null) != (network == null))
        val normalized = settings.normalized()
        val sources = normalized.probeOrder.filter { it in normalized.enabledProbeSources }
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
        suspend fun probeFamily(ipv6: Boolean) = firstAddress(sources) { source ->
            val probe = ProbeEndpoint(source, endpointUrl(source, ipv6), ipv6)
            withTimeoutOrNull(timeoutMs) {
                queryAddress(probe, socksEndpoint, client, timeoutMs)
            }
        }
        val v4 = if (normalized.ipv4Enabled) async(Dispatchers.IO) { probeFamily(false) } else null
        val v6 = if (normalized.ipv6Enabled) async(Dispatchers.IO) { probeFamily(true) } else null
        val ipv4 = v4?.await()
        val ipv6 = v6?.await()
        PublicIpAddressLookup(
            ipv4Results = listOfNotNull(ipv4?.first),
            ipv6Results = listOfNotNull(ipv6?.first),
            timedOut = ipv4?.second == true || ipv6?.second == true
        )
    }

    private fun endpointUrl(source: IpAddressProbeSource, isIpv6: Boolean): String = when (source) {
        IpAddressProbeSource.IPIFY -> if (isIpv6) {
            "https://api6.ipify.org"
        } else {
            "https://api.ipify.org"
        }
        IpAddressProbeSource.IPLARK -> if (isIpv6) {
            "https://6.iplark.com/ip"
        } else {
            "https://iplark.com/ipapi/public/ip"
        }
        IpAddressProbeSource.ICANHAZIP -> if (isIpv6) {
            "https://ipv6.icanhazip.com"
        } else {
            "https://ipv4.icanhazip.com"
        }
    }

    private suspend fun queryAddress(
        probe: ProbeEndpoint,
        endpoint: LocalSocksEndpoint?,
        client: OkHttpClient,
        timeoutMs: Long,
    ): IpAddressProbeResult {
        return try {
            val value = if (endpoint != null) {
                val response = Socks5HttpProbe.fetch(
                    endpoint = endpoint,
                    targetUrl = probe.url,
                    timeoutMs = timeoutMs,
                    followRedirects = false,
                    maxBodyBytes = 2_048
                )
                response.body.takeIf { response.statusCode == 200 }
            } else {
                val request = Request.Builder().url(probe.url).get().build()
                client.newCall(request).readAddress()
            }
            val parsed = value?.trim()?.let { parseAddress(it, probe.isIpv6) }
                ?: return IpAddressProbeResult(probe.source.displayName, null)
            IpAddressProbeResult(
                probe.source.displayName, parsed.display, InetAddress.getByAddress(parsed.bytes).hostAddress
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            IpAddressProbeResult(probe.source.displayName, null)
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

    /** 校验响应地址族并生成去重键，避免把探针响应当作任意主机名解析。 */
    private fun parseAddress(value: String, isIpv6: Boolean): ParsedAddress? {
        if (isIpv6) {
            if (':' !in value || !value.matches(Regex("[0-9a-fA-F:.]+"))) return null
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
