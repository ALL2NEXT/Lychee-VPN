package io.github.all2next.vpn.shared.model.protocol

import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import okio.ByteString.Companion.decodeBase64

internal data class ConfigIssue(val code: String, val field: String, val stage: String = "compatibility",
    val index: Int? = null, val protocol: String? = null)

internal object NodeValidator {
    fun errors(spec: NodeSpec) = buildList {
        val endpoint = spec.endpoint
        if (endpoint.host.isBlank() || endpoint.host.any { it.isWhitespace() || it in "/@?#[]" } ||
            endpoint.port !in 1..65535) add("endpoint")
        if (':' in endpoint.host && (!endpoint.host.matches(Regex("[0-9a-fA-F:.]+")) ||
                runCatching { java.net.InetAddress.getByName(endpoint.host) }.isFailure)) add("ipv6")
        val t = spec.transport
        val s = spec.security
        if (s.kind == Security.REALITY) {
            if (s.reality?.publicKey?.decodeBase64()?.size != 32) add("reality.publicKey")
            if (s.reality?.shortId?.matches(Regex("(?:[0-9a-fA-F]{2}){0,8}")) == false) add("reality.shortId")
            if (s.ech != null) add("reality.ech")
        }
        if (s.kind == Security.NONE && (s.ca != null || s.publicKeyPins.isNotEmpty() || s.certificatePin != null ||
                s.verifyName != null || s.ech != null || s.insecure == true)) add("tls")
        if (t?.earlyData != null && (t.network != Network.WS || t.earlyData < 0)) add("earlyData")
        if (t?.xrayExtra != null && (t.network != Network.XHTTP || !validExtra(t.xrayExtra))) add("extra")
        if (t != null && (t.idle != null || t.ping != null) && t.network !in listOf(Network.GRPC, Network.HTTP)) add("transport.timeout")
        if (t?.earlyHeader != null && t.network != Network.WS) add("earlyDataHeaderName")
        if (s.kind == Security.REALITY && (s.insecure == true || s.certificatePin != null || s.ca != null ||
                s.verifyName != null || s.publicKeyPins.isNotEmpty())) add("reality.certificate")
        if (s.certificatePin != null && certificatePinHashes(s.certificatePin) == null) add("certificatePin")
        if (t != null) {
            if (t.network == Network.XHTTP && t.mode !in listOf(null, "auto", "packet-up", "stream-up", "stream-one")) add("mode")
            if (t.network == Network.GRPC && t.mode !in listOf(null, "gun", "multi")) add("mode")
            if (t.mode != null && t.network !in listOf(Network.GRPC, Network.XHTTP)) add("mode")
            if (t.method != null && t.network != Network.HTTP) add("method")
            if (t.service != null && t.network != Network.GRPC) add("serviceName")
            if (t.authority != null && t.network != Network.GRPC) add("authority")
            if (t.permit != null && t.network != Network.GRPC) add("permitWithoutStream")
            if (t.seed != null && t.network != Network.KCP) add("seed")
            if (t.header != null && !t.header.equals("none", true) && t.network != Network.TCP) add("headerType")
            if (t.hosts.size > 1 && t.network != Network.HTTP &&
                !(t.network == Network.TCP && t.header.equals("http", true))) add("host")
        }
        when (val p = spec.protocol) {
            is Vless -> {
                if (p.uuid.isBlank()) add("uuid")
                if (p.flow != null && (t?.network != Network.TCP || s.kind == Security.NONE)) add("flow")
            }
            is Vmess -> if (p.uuid.isBlank() || (p.alterId ?: 0) < 0) add("vmess.id")
            is Trojan -> if (p.password.isEmpty()) add("password")
            is AnyTls -> {
                if (p.password.isEmpty()) add("password")
                if ((p.minIdle ?: 0) < 0) add("min_idle_session")
            }
            is Shadowsocks -> {
                if (p.password.isEmpty() || p.method.isEmpty()) add("credentials")
                if (p.method.startsWith("2022-")) {
                    val size = if (p.method == "2022-blake3-aes-128-gcm") 16 else 32
                    if (p.password.split(':').any { it.decodeBase64()?.size != size }) add("ss2022.key")
                }
            }
            is Hysteria -> {
                if (p.authBase64 != null && (p.auth != null || p.authBase64.decodeBase64() == null)) add("auth")
                if (!validPorts(p.ports)) add("ports")
            }
            is Hysteria2 -> {
                if (p.password.isEmpty()) add("password")
                if (p.obfs != null && (p.obfs != "salamander" || p.obfsPassword.isNullOrEmpty())) add("obfs")
                if (!validPorts(p.ports)) add("ports")
                if (p.udpIdle != null && p.udpIdle.nanos !in 2000000000L..600000000000L) add("udpIdleTimeout")
            }
            is WireGuard -> {
                if (p.privateKey.isBlank() || p.publicKey.isBlank()) add("wireguard.key")
                if (p.reserved != null && (p.reserved.size != 3 || p.reserved.any { it !in 0..255 })) add("reserved")
                if (p.keepalive != null && p.keepalive !in 0..65535) add("keepalive")
            }
            is Tuic -> if (p.uuid.isBlank()) add("tuic.uuid")
            is Masque -> if (p.privateKey.isBlank() || p.publicKey.isBlank() || p.addresses.isEmpty()) add("warp")
            is Naive -> if (p.username.isNullOrBlank() || p.password.isNullOrEmpty()) add("naive.credentials")
            is Socks, is Http -> Unit
        }
        when (spec.protocol) {
            is AnyTls, is Tuic, is Hysteria, is Hysteria2, is Masque, is Naive -> if (s.kind != Security.TLS) add("tls")
            is WireGuard, is Shadowsocks, is Socks -> if (s.kind != Security.NONE) add("security")
            is Http -> if (s.kind == Security.REALITY) add("security")
            else -> Unit
        }
    }

    private val xhttpFields = setOf(
        "headers", "xPaddingBytes", "xPaddingObfsMode", "xPaddingKey", "xPaddingHeader", "xPaddingPlacement",
        "xPaddingMethod", "uplinkHTTPMethod", "sessionIDPlacement", "sessionIDKey", "sessionIDTable",
        "sessionIDLength", "seqPlacement", "seqKey", "uplinkDataPlacement", "uplinkDataKey", "uplinkChunkSize",
        "noGRPCHeader", "noSSEHeader", "scMaxEachPostBytes", "scMinPostsIntervalMs", "scMaxBufferedPosts",
        "scStreamUpServerSecs", "serverMaxHeaderBytes", "xmux"
    )
    private val xmuxFields = setOf("maxConcurrency", "maxConnections", "cMaxReuseTimes",
        "hMaxRequestTimes", "hMaxReusableSecs", "hKeepAlivePeriod")

    private fun validExtra(value: String): Boolean = objectValue(value).entrySet().all { (key, field) ->
        key in xhttpFields && when (key) {
            "headers" -> field.isJsonObject && field.asJsonObject.entrySet().all { (name, v) ->
                name.matches(Regex("[A-Za-z0-9_-]+")) && v.isJsonPrimitive &&
                    v.asString.none { it == '\r' || it == '\n' }
            }
            "xmux" -> field.isJsonObject && field.asJsonObject.entrySet().all { it.key in xmuxFields && it.value.isJsonPrimitive }
            else -> field.isJsonPrimitive
        }
    }

    private fun validPorts(ranges: List<String>) = ranges.isNotEmpty() && ranges.all { range ->
        val ports = range.split('-').map { it.toIntOrNull() ?: 0 }
        ports.size <= 2 && ports.all { it in 1..65535 } && ports.first() <= ports.last()
    }
}
