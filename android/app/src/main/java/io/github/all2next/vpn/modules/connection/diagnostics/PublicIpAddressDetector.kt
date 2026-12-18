package io.github.all2next.vpn.modules.connection.diagnostics

import android.net.Network
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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

/** 同时请求所有启用的探针，合并相同地址并保留来源。 */
internal suspend fun probeAddresses(
    settings: IpAddressTestSettings,
    query: suspend (IpAddressProbeSource, Boolean) -> IpAddressProbeResult?
): PublicIpAddressLookup = coroutineScope {
    val families = listOf(false, true).filter { if (it) settings.ipv6Enabled else settings.ipv4Enabled }
    val replies = settings.enabledProbeSources.flatMap { source ->
        // ipwho.is 只有一个自动识别地址族的入口，双栈时也只请求一次。
        val targets = if (source == IpAddressProbeSource.IPWHOIS) families.take(1) else families
        targets.map { ipv6 -> async { query(source, ipv6) } }
    }.awaitAll()
    fun addresses(ipv6: Boolean) = replies.filterNotNull()
        .filter { ipv6 in families && it.address?.contains(':') == ipv6 }
        .groupBy { it.normalizedAddress ?: it.address }
        .values.map { matches ->
            matches.first().copy(source = matches.joinToString("、") { it.source })
        }
    val v4 = addresses(false)
    val v6 = addresses(true)
    PublicIpAddressLookup(v4, v6, v4.isEmpty() && v6.isEmpty() && replies.any { it == null })
}

internal fun probeAddressText(source: IpAddressProbeSource, body: String): String? = when (source) {
    IpAddressProbeSource.IPLARK -> body.trim()
    IpAddressProbeSource.IPWHOIS -> runCatching {
        val json = JsonParser.parseString(body).asJsonObject
        json["ip"]?.asString?.takeIf { json["success"]?.asBoolean == true }
    }.getOrNull()
}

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
        probeAddresses(normalized) { source, ipv6 ->
            val probe = ProbeEndpoint(source, endpointUrl(source, ipv6), ipv6)
            withTimeoutOrNull(timeoutMs) {
                queryAddress(probe, socksEndpoint, client, timeoutMs)
            }
        }
    }

    private fun endpointUrl(source: IpAddressProbeSource, isIpv6: Boolean): String = when (source) {
        IpAddressProbeSource.IPWHOIS -> "https://ipwho.is/?fields=ip,success"
        IpAddressProbeSource.IPLARK -> if (isIpv6) {
            "https://6.iplark.com/ip"
        } else {
            "https://iplark.com/ipapi/public/ip"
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
            val parsed = value?.let { probeAddressText(probe.source, it) }?.let { parseAddress(it, if (probe.source == IpAddressProbeSource.IPWHOIS) ':' in it else probe.isIpv6) }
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
