package io.github.all2next.vpn.shared.model.protocol

import okio.ByteString.Companion.decodeBase64
import java.math.BigDecimal
import com.google.gson.JsonParser
import com.google.gson.JsonObject

internal fun JsonObject.fields(): Map<String, String> = entrySet().filterNot { it.value.isJsonNull }.associate { (k, v) ->
    k to when {
        v.isJsonPrimitive -> v.asString
        v.isJsonArray -> v.asJsonArray.joinToString(",") { it.asString }
        else -> v.toString()
    }
}

internal fun objectValue(text: String): JsonObject {
    var json = JsonParser.parseString(text)
    repeat(3) {
        if (json.isJsonObject) return json.asJsonObject
        json = JsonParser.parseString(json.asString)
    }
    throw IllegalArgumentException("INVALID_PARAMETER: json")
}

internal fun keyOf(key: String) = key.lowercase().replace("-", "").replace("_", "")

internal object DurationNormalizer {
    private val part = Regex("""(\d+(?:\.\d+)?)(ns|us|µs|ms|s|m|h)""")
    private val scale = mapOf("ns" to 1L, "us" to 1000L, "µs" to 1000L, "ms" to 1000000L,
        "s" to 1000000000L, "m" to 60000000000L, "h" to 3600000000000L)
    fun parse(raw: String, seconds: Boolean, field: String): TimeSpan {
        val text = if (seconds && raw.toBigDecimalOrNull() != null) raw + "s" else raw
        var end = 0
        var total = BigDecimal.ZERO
        part.findAll(text).forEach {
            require(it.range.first == end) { "INVALID_DURATION: $field" }
            total += it.groupValues[1].toBigDecimal() * scale.getValue(it.groupValues[2]).toBigDecimal()
            end = it.range.last + 1
        }
        require(end > 0 && end == text.length) { "INVALID_DURATION: $field" }
        return TimeSpan(total.longValueExact())
    }
}

internal class Parameters(private val fields: Map<String, String>) {
    private val used = mutableSetOf<String>()
    val unknown get() = fields.filterKeys { it !in used }
    fun get(vararg names: String): String? {
        val keys = names.map(::keyOf)
        val matches = fields.filterKeys { keyOf(it) in keys }
        used.addAll(matches.keys)
        val values = matches.values.map(String::trim).filter(String::isNotBlank).distinct()
        require(values.size <= 1) { "INVALID_PARAMETER: " + names.first() }
        return values.firstOrNull()
    }
    fun int(vararg names: String) = get(*names)?.let {
        requireNotNull(it.toIntOrNull()) { "INVALID_PARAMETER: " + names.first() }
    }
    fun bool(vararg names: String) = get(*names)?.let {
        requireNotNull(boolean(it)) { "INVALID_PARAMETER: " + names.first() }
    }
    private fun boolean(value: String) = when (value.lowercase()) {
        "yes", "true", "on", "1" -> true
        "no", "false", "off", "0" -> false
        else -> null
    }
    fun list(vararg names: String) = get(*names)?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
    fun duration(name: String, seconds: Boolean, vararg aliases: String) =
        get(name, *aliases)?.let { DurationNormalizer.parse(it, seconds, name) }
    fun bandwidth(name: String) = get(name, name + "Mbps", name + "speed")?.let { text ->
        val match = requireNotNull(Regex("""(?i)(\d+(?:\.\d+)?)\s*([kmg]?)(?:bps|bit/s)?""").matchEntire(text)) {
            "INVALID_PARAMETER: $name"
        }
        match.groupValues[1].toBigDecimal().scaleByPowerOfTen(when (match.groupValues[2].lowercase()) {
            "k" -> -3
            "g" -> 3
            else -> 0
        }).intValueExact().also { require(it >= 0) }
    }

    fun extensions(): ExtensionOptions {
        val singBox = get("singBoxMux")?.let { value ->
            val fields = Parameters(objectValue(value).fields())
            with(fields) {
                val result = SingBoxMux(get("protocol"), int("maxConnections"), int("minStreams"),
                    int("maxStreams"), bool("padding"))
                require(unknown.isEmpty()) { "UNSUPPORTED_EXTENSION: singBoxMux" }
                result
            }
        }
        val xray = get("xrayMux")?.let { value ->
            with(Parameters(objectValue(value).fields())) {
                val result = XrayMux(int("concurrency"), int("xudpConcurrency"), get("xudpProxyUDP443"))
                require(unknown.isEmpty()) { "UNSUPPORTED_EXTENSION: xrayMux" }
                result
            }
        }
        return ExtensionOptions(singBox, xray)
    }

    fun transport(vmess: Boolean): TransportOptions {
        val raw = if (vmess) get("net", "network") else get("type", "network")
        val network = when (raw?.lowercase()) {
            null, "tcp", "none", "raw" -> Network.TCP
            "ws", "websocket" -> Network.WS
            "grpc", "gun" -> Network.GRPC
            "http", "h2" -> Network.HTTP
            "httpupgrade", "http-upgrade" -> Network.HTTPUPGRADE
            "xhttp", "splithttp", "split-http" -> Network.XHTTP
            "kcp", "mkcp" -> Network.KCP
            "quic" -> Network.QUIC
            else -> throw IllegalArgumentException("UNSUPPORTED_TRANSPORT")
        }
        val options = get("xhttpOptions")?.let(::objectValue)
        require(options == null || network == Network.XHTTP) { "INVALID_PARAMETER: xhttpOptions" }
        fun option(name: String): String? {
            val direct = get(name)
            val nested = options?.get(name)?.let { if (it.isJsonPrimitive) it.asString else it.toString() }
            require(nested == null || direct == null || nested == direct) { "INVALID_PARAMETER: $name" }
            return direct ?: nested
        }
        val originalPath = option("path")
        val inlineEarly = if (network == Network.WS) originalPath?.let {
            Regex("""[?&]ed=(\d+)(?=&|$)""").find(it)
        } else null
        val path = if (inlineEarly != null && originalPath != null) {
            val before = originalPath.substring(0, inlineEarly.range.first)
            val after = originalPath.substring(inlineEarly.range.last + 1)
            before + if ('?' !in before && after.startsWith('&')) "?" + after.drop(1) else after
        } else originalPath
        val early = int("ed", "maxEarlyData")
        val inlineValue = inlineEarly?.groupValues?.get(1)?.toInt()
        require(early == null || inlineValue == null || early == inlineValue) { "INVALID_PARAMETER: ed" }
        val host = option("host")
        val quic = vmess && network == Network.QUIC
        return TransportOptions(network, host?.split(',')?.map(String::trim).orEmpty(), path,
            if (vmess) get("headerType") ?: get("type") else get("headerType"),
            get("serviceName"), get("authority"), option("mode"), get("method"),
            early ?: inlineValue, get("eh", "earlyDataHeaderName") ?: "Sec-WebSocket-Protocol".takeIf { inlineValue != null },
            duration("idleTimeout", false), duration("pingTimeout", false), bool("permitWithoutStream"),
            get("seed"), get("quicSecurity") ?: host.takeIf { quic }, get("key") ?: path.takeIf { quic },
            option("extra")?.let { objectValue(it).toString() })
    }

    fun security(scheme: String): SecurityOptions {
        val mode = if (scheme == "vmess") get("tls") else get("security", "tls")
        val kind = when (mode?.lowercase()) {
            "none", "0", "false" -> Security.NONE
            "tls", "true", "1" -> Security.TLS
            "reality" -> Security.REALITY
            null -> when (scheme) {
                "https", "naive", "naive+https", "trojan", "anytls", "hysteria", "hy", "hysteria2", "hy2", "tuic", "masque" -> Security.TLS
                else -> Security.NONE
            }
            else -> throw IllegalArgumentException("UNSUPPORTED_SECURITY")
        }
        return SecurityOptions(kind, get("sni", "serverName", "peer"), list("alpn"),
            get("fp", "fingerprint", "clientFingerprint")?.lowercase()?.takeUnless { it in listOf("default", "none") },
            bool("insecure", "allowInsecure", "skipCertVerify", "skipCertVerification"),
            get("certificate", "cert", "ca"), list("certificatePublicKeySha256"),
            get("pinSHA256", "pinnedPeerCertSha256", "pcs"), get("verifyPeerCertByName", "vcn"),
            get("minVersion"), get("maxVersion"),
            if (kind == Security.REALITY) Reality(get("pbk", "publicKey"), get("sid", "shortId"), get("spx", "spiderX")) else null,
            ech())
    }

    fun ech(): Ech? {
        val raw = get("ech")
        val enabled = bool("echEnabled") ?: raw?.let(::boolean)
        val config = get("echConfigList", "echConfig", "echConfigs") ?: raw?.takeIf { boolean(it) == null }
        var query = get("echQueryServerName", "queryServerName")
        if (enabled == false || enabled == null && config == null && query == null) return null
        val dns = config?.takeIf { "://" in it }?.let {
            if ('+' in it.substringBefore("://")) {
                query = query ?: it.substringBefore('+')
                it.substringAfter('+')
            } else it
        }
        require(dns == null || dns.substringBefore("://") in listOf("https", "tls", "udp", "tcp")) { "INVALID_PARAMETER: ech" }
        return Ech(config?.takeIf { dns == null }?.let(::normalizeEchConfig), query, dns, get("echForceQuery"))
    }
}

/** 解析十六进制（可带冒号）的证书 SHA-256 指纹列表；格式无效时返回 null。 */
internal fun certificatePinHashes(value: String): List<ByteArray>? {
    val parts = value.split(',').map(String::trim).filter(String::isNotEmpty)
    if (parts.isEmpty()) return null
    return parts.map { raw ->
        val hex = raw.replace(":", "")
        if (hex.length != 64 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        ByteArray(32) { index -> hex.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }
}

internal fun normalizeEchConfig(raw: String): String {
    val value = raw.trim()
    val encoded = if (value.startsWith("-----BEGIN ECH CONFIGS-----")) {
        require(value.endsWith("-----END ECH CONFIGS-----")) { "ECH PEM 配置不完整" }
        value.removePrefix("-----BEGIN ECH CONFIGS-----").removeSuffix("-----END ECH CONFIGS-----")
    } else value
    val bytes = encoded.filterNot(Char::isWhitespace).decodeBase64()
        ?: throw IllegalArgumentException("ECH 配置不是有效的 Base64 ECHConfigList")
    require(bytes.size > 2 && ((bytes[0].toInt() and 255) shl 8 or (bytes[1].toInt() and 255)) == bytes.size - 2) {
        "ECHConfigList 长度无效"
    }
    return bytes.base64()
}
