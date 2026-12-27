package io.github.all2next.vpn.modules.home.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.network.NetworkClient
import java.io.IOException
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal enum class IpAddressType {
    RESIDENTIAL,
    MOBILE,
    BUSINESS,
    HOSTING,
}

internal enum class IpQualityLevel {
    GOOD,
    NORMAL,
    RISKY,
}

internal enum class IpQualitySource {
    IP_LOCATE,
    IP_QUERY,
    PROXY_CHECK,
    IDENT_ME,
    IP_API_IS,
}

/** 单个数据源明确报告的代理、Tor 或滥用标记；null 表示该源没有报告这一项。 */
internal data class IpSourceReport(
    val source: IpQualitySource,
    val vpn: Boolean? = null,
    val proxy: Boolean? = null,
    val tor: Boolean? = null,
    val abuser: Boolean? = null,
)

internal data class IpQuality(
    val ip: String,
    val type: IpAddressType,
    val reports: List<IpSourceReport>,
    val organization: String?,
    val asn: Long?,
) {
    val score: Int?
        get() {
            if (reports.none { it.vpn != null && it.proxy != null && it.tor != null }) return null
            var value = when (type) {
                IpAddressType.RESIDENTIAL, IpAddressType.MOBILE -> 100
                IpAddressType.BUSINESS -> 90
                IpAddressType.HOSTING -> 75
            }
            for (flag in IpQualityFlag.entries) {
                val answers = reports.mapNotNull { report -> report.flag(flag) }
                val hits = answers.count { it }
                if (hits == 0 || answers.isEmpty()) continue
                val points = when (flag) {
                    IpQualityFlag.VPN -> (15.0 * hits / answers.size).roundToInt()
                    IpQualityFlag.PROXY -> (20.0 * hits / answers.size).roundToInt()
                    IpQualityFlag.TOR -> 70
                    IpQualityFlag.ABUSER -> 55
                }
                value -= points
            }
            return max(0, value)
        }

    val level: IpQualityLevel?
        get() = when (val value = score) {
            null -> null
            in 80..100 -> IpQualityLevel.GOOD
            in 50..79 -> IpQualityLevel.NORMAL
            else -> IpQualityLevel.RISKY
        }
}

private enum class IpQualityFlag {
    VPN,
    PROXY,
    TOR,
    ABUSER,
}

private fun IpSourceReport.flag(flag: IpQualityFlag): Boolean? = when (flag) {
    IpQualityFlag.VPN -> vpn
    IpQualityFlag.PROXY -> proxy
    IpQualityFlag.TOR -> tor
    IpQualityFlag.ABUSER -> abuser
}

private data class SourceAnswer(
    val report: IpSourceReport,
    val type: IpAddressType?,
    val assumesResidential: Boolean,
    val organization: String?,
    val asn: Long?,
)

/**
 * 复用 FlClash 的两轮数据源合并与评分规则，但只请求 Android 网络安全配置允许的 HTTPS 接口。
 * 成功结果缓存三天，失败结果短暂缓存，避免每次自动切换都重复探测同一地址。
 */
internal class IpQualityLookup(
    private val clock: () -> Long = System::nanoTime,
    private val fetch: suspend (IpQualitySource, String) -> String? = { source, ip ->
        requestBody(source, ip)
    }
) {
    private data class CachedLookup(val result: IpQuality?, val expiresAt: Long)

    private val cache = object : LinkedHashMap<InetAddress, CachedLookup>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<InetAddress, CachedLookup>) = size > 256
    }
    private val locks = Array(64) { Mutex() }

    suspend fun lookup(address: String): IpQuality? =
        parseNumericAddress(address)?.let { get(it) }

    suspend fun get(address: InetAddress): IpQuality? {
        if (!canQueryRemote(address)) return null
        return locks[(address.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            synchronized(cache) { cache[address] }
                ?.takeIf { it.expiresAt > clock() }
                ?.let { return@withLock it.result }
            val result = try {
                query(address)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val ttl = if (result == null) FAILURE_TTL_NANOS else SUCCESS_TTL_NANOS
            synchronized(cache) {
                cache[address] = CachedLookup(result, clock() + ttl)
            }
            result
        }
    }

    private suspend fun query(address: InetAddress): IpQuality? {
        val ip = address.hostAddress ?: return null
        val answers = mutableListOf<SourceAnswer>()
        for (wave in WAVES) {
            answers += coroutineScope {
                wave.map { source ->
                    async {
                        val body = try {
                            fetch(source, ip)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        body?.let { parse(source, ip, it) }
                    }
                }.awaitAll().filterNotNull()
            }
            merge(ip, answers)?.let { return it }
        }
        return null
    }

    companion object {
        private const val SUCCESS_TTL_NANOS = 3L * 24L * 60L * 60L * 1_000_000_000L
        private const val FAILURE_TTL_NANOS = 5L * 60L * 1_000_000_000L

        private val WAVES = listOf(
            listOf(IpQualitySource.IP_LOCATE, IpQualitySource.IP_QUERY, IpQualitySource.PROXY_CHECK),
            listOf(IpQualitySource.IDENT_ME, IpQualitySource.IP_API_IS),
        )

        private val client by lazy {
            NetworkClient.withUserAgent(OkHttpClient.Builder())
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .callTimeout(7, TimeUnit.SECONDS)
                .followRedirects(false)
                .build()
        }

        private fun merge(ip: String, answers: List<SourceAnswer>): IpQuality? {
            val stated = answers.mapNotNull { it.type }
            val type = when {
                IpAddressType.HOSTING in stated -> IpAddressType.HOSTING
                IpAddressType.MOBILE in stated -> IpAddressType.MOBILE
                stated.isNotEmpty() -> stated.first()
                answers.any { it.assumesResidential } -> IpAddressType.RESIDENTIAL
                else -> null
            } ?: return null
            return IpQuality(
                ip = ip,
                type = type,
                reports = answers.map { it.report },
                organization = answers.mapNotNull { it.organization }.firstOrNull(),
                asn = answers.mapNotNull { it.asn }.firstOrNull(),
            )
        }

        private fun parse(source: IpQualitySource, ip: String, body: String): SourceAnswer? =
            try {
                val json = JsonParser.parseString(body).asJsonObject
                when (source) {
                    IpQualitySource.IP_LOCATE -> parseIpLocate(json)
                    IpQualitySource.IP_QUERY -> parseIpQuery(json)
                    IpQualitySource.PROXY_CHECK -> parseProxyCheck(ip, json)
                    IpQualitySource.IDENT_ME -> parseIdentMe(ip, json)
                    IpQualitySource.IP_API_IS -> parseIpApiIs(json)
                }
            } catch (_: Exception) {
                null
            }

        private fun parseIdentMe(ip: String, json: JsonObject): SourceAnswer? {
            if (string(json, "ip") != ip) return null
            return answer(
                IpSourceReport(IpQualitySource.IDENT_ME),
                type = declaredType(json.get("type")),
                organization = text(json, "aso"),
                asn = asn(json.get("asn")),
            )
        }

        private fun parseIpQuery(json: JsonObject): SourceAnswer? {
            val risk = requiredObject(json.get("risk"))
            val isp = objectOrNull(json.get("isp")) ?: JsonObject()
            return answer(
                IpSourceReport(
                    source = IpQualitySource.IP_QUERY,
                    vpn = reported(risk, "is_vpn"),
                    proxy = reported(risk, "is_proxy"),
                    tor = reported(risk, "is_tor"),
                ),
                type = pickType(
                    hosting = flag(risk, "is_datacenter"),
                    mobile = flag(risk, "is_mobile"),
                ),
                assumesResidential = true,
                organization = text(isp, "org") ?: text(isp, "isp"),
                asn = asn(isp.get("asn")),
            )
        }

        private fun parseIpLocate(json: JsonObject): SourceAnswer? {
            val privacy = objectOrNull(json.get("privacy")) ?: JsonObject()
            val company = objectOrNull(json.get("company")) ?: JsonObject()
            val asnObject = objectOrNull(json.get("asn")) ?: JsonObject()
            return answer(
                IpSourceReport(
                    source = IpQualitySource.IP_LOCATE,
                    vpn = reported(privacy, "is_vpn"),
                    proxy = reported(privacy, "is_proxy"),
                    tor = reported(privacy, "is_tor"),
                    abuser = reported(privacy, "is_abuser"),
                ),
                type = pickType(
                    hosting = flag(privacy, "is_hosting"),
                    declared = declaredType(company.get("type")) ?: declaredType(asnObject.get("type")),
                ),
                organization = text(company, "name") ?: text(asnObject, "name"),
                asn = asn(asnObject.get("asn")),
            )
        }

        private fun parseProxyCheck(ip: String, json: JsonObject): SourceAnswer? {
            when (string(json, "status")) {
                "ok", "warning" -> Unit
                else -> return null
            }
            val queried = parseNumericAddress(ip)
            val result = objectOrNull(json.get(ip)) ?: json.entrySet()
                .firstOrNull { (key, value) ->
                    value.isJsonObject && queried != null && parseNumericAddress(key) == queried
                }?.value?.asJsonObject
                ?: error("Missing JSON object")
            val network = objectOrNull(result.get("network")) ?: JsonObject()
            val detections = objectOrNull(result.get("detections")) ?: JsonObject()
            val networkType = string(network, "type")
            val compromised = reported(detections, "compromised")
            val scraper = reported(detections, "scraper")
            return answer(
                IpSourceReport(
                    source = IpQualitySource.PROXY_CHECK,
                    vpn = reported(detections, "vpn"),
                    proxy = reported(detections, "proxy"),
                    tor = reported(detections, "tor"),
                    abuser = when {
                        compromised == null && scraper == null -> null
                        else -> compromised == true || scraper == true
                    },
                ),
                type = pickType(
                    hosting = flag(detections, "hosting") || networkType == "Hosting",
                    mobile = networkType == "Wireless",
                    declared = when (networkType) {
                        "Residential" -> IpAddressType.RESIDENTIAL
                        "Business" -> IpAddressType.BUSINESS
                        else -> null
                    },
                ),
                organization = text(network, "organisation"),
                asn = asn(network.get("asn")),
            )
        }

        private fun parseIpApiIs(json: JsonObject): SourceAnswer? {
            val company = objectOrNull(json.get("company")) ?: JsonObject()
            val asnObject = objectOrNull(json.get("asn")) ?: JsonObject()
            return answer(
                IpSourceReport(
                    source = IpQualitySource.IP_API_IS,
                    vpn = reported(json, "is_vpn"),
                    proxy = reported(json, "is_proxy"),
                    tor = reported(json, "is_tor"),
                    abuser = reported(json, "is_abuser"),
                ),
                type = pickType(
                    hosting = flag(json, "is_datacenter"),
                    mobile = flag(json, "is_mobile"),
                    declared = declaredType(company.get("type")) ?: declaredType(asnObject.get("type")),
                ),
                organization = text(company, "name") ?: text(asnObject, "org"),
                asn = asn(asnObject.get("asn")),
            )
        }

        private fun answer(
            report: IpSourceReport,
            type: IpAddressType?,
            assumesResidential: Boolean = false,
            organization: String? = null,
            asn: Long? = null,
        ): SourceAnswer? {
            val silent = type == null && !assumesResidential &&
                report.vpn == null && report.proxy == null && report.tor == null && report.abuser == null
            if (silent) return null
            return SourceAnswer(report, type, assumesResidential, organization, asn)
        }

        private fun pickType(
            hosting: Boolean,
            mobile: Boolean = false,
            declared: IpAddressType? = null,
        ): IpAddressType? = when {
            hosting || declared == IpAddressType.HOSTING -> IpAddressType.HOSTING
            mobile -> IpAddressType.MOBILE
            else -> declared
        }

        private fun declaredType(value: JsonElement?): IpAddressType? =
            when (value?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.lowercase(Locale.ROOT)) {
                "isp" -> IpAddressType.RESIDENTIAL
                "business", "education", "government", "banking" -> IpAddressType.BUSINESS
                "hosting" -> IpAddressType.HOSTING
                else -> null
            }

        private fun objectOrNull(value: JsonElement?): JsonObject? =
            value?.takeIf { it.isJsonObject }?.asJsonObject

        private fun requiredObject(value: JsonElement?): JsonObject =
            objectOrNull(value) ?: error("Missing JSON object")

        private fun flag(json: JsonObject, name: String): Boolean =
            json.get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean == true

        private fun reported(json: JsonObject, name: String): Boolean? =
            json.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

        private fun string(json: JsonObject, name: String): String? =
            json.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun text(json: JsonObject, name: String): String? =
            string(json, name)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 }

        private fun asn(value: JsonElement?): Long? {
            val primitive = value?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
            val number = when {
                primitive.isNumber -> primitive.asString.toLongOrNull()
                primitive.isString -> Regex("\\d+").find(primitive.asString)?.value?.toLongOrNull()
                else -> null
            }
            return number?.takeIf { it in 1L..0xffff_ffffL }
        }

        private fun urlOf(source: IpQualitySource, ip: String): HttpUrl = when (source) {
            IpQualitySource.IDENT_ME -> HttpUrl.Builder()
                .scheme("https").host("ident.me").addPathSegment("json").build()
            IpQualitySource.IP_QUERY -> HttpUrl.Builder()
                .scheme("https").host("api.ipquery.io")
                .addPathSegment(ip).addQueryParameter("format", "json").build()
            IpQualitySource.IP_LOCATE -> HttpUrl.Builder()
                .scheme("https").host("iplocate.io")
                .addPathSegment("api").addPathSegment("lookup").addPathSegment(ip).build()
            IpQualitySource.PROXY_CHECK -> HttpUrl.Builder()
                .scheme("https").host("proxycheck.io")
                .addPathSegment("v3").addPathSegment(ip).build()
            IpQualitySource.IP_API_IS -> HttpUrl.Builder()
                .scheme("https").host("api.ipapi.is")
                .addQueryParameter("q", ip).build()
        }

        private suspend fun requestBody(source: IpQualitySource, ip: String): String? {
            val call = client.newCall(Request.Builder().url(urlOf(source, ip)).get().build())
            return suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

                    override fun onResponse(call: Call, response: Response) {
                        val body = response.use {
                            if (it.isSuccessful) runCatching { it.body?.string() }.getOrNull() else null
                        }
                        continuation.resume(body)
                    }
                })
            }
        }
    }
}
