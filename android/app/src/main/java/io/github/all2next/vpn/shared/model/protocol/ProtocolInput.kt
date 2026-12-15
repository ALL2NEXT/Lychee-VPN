package io.github.all2next.vpn.shared.model.protocol

import com.google.gson.JsonObject
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import java.net.IDN
import java.net.URLDecoder
import okio.ByteString.Companion.decodeBase64

internal fun decodeComponent(value: String) = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
internal fun decodePayload(value: String) = requireNotNull(value.decodeBase64()) { "INVALID_BASE64" }.utf8()

internal data class ProtocolInput(
    val scheme: String, val userInfo: String?, val server: String, val port: String,
    val query: Map<String, String>, val name: String?, val format: SourceFormat, val original: String,
    val username: String? = null, val password: String? = null, val vmessPayload: String? = null
) {
    override fun toString() = "ProtocolInput($format)"

    companion object {
        fun vmess(json: JsonObject, original: String, format: SourceFormat): ProtocolInput {
            val f = json.fields()
            val tls = json.get("tls")?.takeIf { it.isJsonObject }?.asJsonObject
            val values = f.toMutableMap()
            if (tls != null) {
                values.putAll(tls.fields())
                values["tls"] = if (tls.get("enabled")?.asBoolean != false) "tls" else "none"
                tls.getAsJsonObject("reality")?.let {
                    values.putAll(it.fields())
                    if (it.get("enabled")?.asBoolean != false) values["tls"] = "reality"
                }
            }
            return ProtocolInput("vmess", f["id"], f.getValue("add"), f.getValue("port"),
                values, f["ps"], format, original, vmessPayload = json.toString())
        }

        fun uri(link: String): ProtocolInput {
            val scheme = link.substringBefore("://").lowercase()
            val body = link.substringAfter("://").substringBefore('#')
            if (scheme == "vmess") return vmess(objectValue(decodePayload(decodeComponent(body))), link, SourceFormat.URI)
            val params = mutableMapOf<String, String>()
            body.substringAfter('?', "").split('&').filter(String::isNotEmpty).forEach {
                val key = decodeComponent(it.substringBefore('='))
                val value = decodeComponent(it.substringAfter('=', ""))
                require(params.put(key, value)?.let { old -> old == value } != false) { "INVALID_PARAMETER: duplicate" }
            }
            var authority = body.substringBefore('?')
            val legacy = scheme == "ss" && '@' !in authority
            if (legacy) authority = decodePayload(decodeComponent(authority))
            val endpoint = authority.substringAfterLast('@').substringBefore('/')
            require(':' !in endpoint || endpoint.startsWith('[') || endpoint.count { it == ':' } == 1) { "INVALID_URI: ipv6" }
            val host = endpoint.substringBeforeLast(':').removeSurrounding("[", "]")
            val port = endpoint.substringAfterLast(':', when {
                scheme.startsWith("socks") -> "1080"
                scheme == "http" -> "80"
                scheme in setOf("https", "trojan", "naive", "naive+https", "tuic", "anytls", "masque") -> "443"
                else -> ""
            })
            val raw = authority.substringBeforeLast('@', "").takeIf { it.isNotEmpty() }
            var auth = if (legacy) raw else raw?.let(::decodeComponent)
            if (scheme == "ss" && auth != null && ':' !in auth) auth = decodePayload(auth)
            val split = raw?.contains(':') == true && (scheme.startsWith("socks") || scheme.startsWith("http") || scheme.startsWith("naive") || scheme == "tuic")
            return ProtocolInput(scheme, auth, host, port, params,
                link.substringAfter('#', "").takeIf(String::isNotBlank)?.let(::decodeComponent),
                SourceFormat.URI, link,
                if (split) decodeComponent(raw.substringBefore(':')) else null,
                if (split) decodeComponent(raw.substringAfter(':')) else null)
        }
    }

    fun normalize(): NodeSpec {
        val type = when (scheme) {
            "hy" -> NodeType.HYSTERIA
            "hy2" -> NodeType.HYSTERIA2
            "socks4", "socks4a", "socks5" -> NodeType.SOCKS
            "https" -> NodeType.HTTP
            "naive+https" -> NodeType.NAIVE
            "wg" -> NodeType.WIREGUARD
            else -> NodeType.entries.firstOrNull { it.protocol == scheme } ?: NodeType.UNKNOWN
        }
        val host = server.trim().removeSurrounding("[", "]").let {
            if (':' in it) it else IDN.toASCII(it)
        }
        val ports = if (type == NodeType.HYSTERIA || type == NodeType.HYSTERIA2) port.replace(':', '-').split(',') else listOf(port)
        val endpoint = Endpoint(host, ports.first().substringBefore('-').toInt())
        val p = Parameters(query)
        val auth = userInfo.orEmpty()
        val user = username ?: userInfo?.substringBefore(':')
        val pass = password ?: userInfo?.substringAfter(':', "")
        val protocol = with(p) {
            when (type) {
                NodeType.VLESS -> Vless(auth, get("flow"), get("encryption"), get("packetEncoding"))
                NodeType.VMESS -> {
                    get("add"); get("port"); get("ps"); get("id"); get("v")
                    Vmess(auth, int("aid", "alterId"), get("scy") ?: get("security"),
                        bool("globalPadding"), bool("authenticatedLength"), get("packetEncoding"))
                }
                NodeType.TROJAN -> Trojan(auth, get("flow"))
                NodeType.SHADOWSOCKS -> {
                    val plugin = get("plugin")
                    Shadowsocks(auth.substringBefore(':').lowercase(), auth.substringAfter(':', ""),
                        plugin?.substringBefore(';'), plugin?.substringAfter(';', "")?.replace("\\=", "=")?.ifBlank { null },
                        bool("udpOverTcp", "uot"), get("network"))
                }
                NodeType.ANYTLS -> AnyTls(userInfo ?: get("password", "pass", "token").orEmpty(),
                    duration("idleSessionCheckInterval", true), duration("idleSessionTimeout", true), int("minIdleSession"))
                NodeType.HYSTERIA -> {
                    require(get("protocol")?.lowercase() in listOf(null, "udp")) { "UNSUPPORTED_TRANSPORT" }
                    Hysteria(userInfo ?: get("auth", "authStr"), get("authBase64"), get("mport", "ports")?.replace(':', '-')?.split(',') ?: ports,
                        duration("hopInterval", true, "interval"), bandwidth("up"), bandwidth("down"), get("obfs"), get("network"))
                }
                NodeType.HYSTERIA2 -> Hysteria2(auth, get("mport", "ports")?.replace(':', '-')?.split(',') ?: ports,
                    duration("hopInterval", true, "interval"), bandwidth("up"), bandwidth("down"),
                    get("obfs"), get("obfsPassword"), get("network"), duration("udpIdleTimeout", true))
                NodeType.TUIC -> Tuic(get("uuid", "id") ?: user.orEmpty(), get("password", "token") ?: pass,
                    get("congestionControl", "cc"), get("udpRelayMode"), get("network"), duration("heartbeat", false),
                    bool("zeroRttHandshake", "0rtt", "reduceRtt"), bool("udpOverStream"))
                NodeType.WIREGUARD -> WireGuard(userInfo ?: get("privateKey").orEmpty(), get("publicKey", "peerPublicKey").orEmpty(),
                    list("address", "localAddress"), list("allowedIps"), get("preSharedKey"),
                    get("reserved")?.split(',')?.map { it.trim().toInt() }, int("mtu"), int("workers"), int("keepalive", "persistentKeepalive", "persistentKeepaliveInterval"))
                NodeType.SOCKS -> Socks(scheme.removePrefix("socks").ifEmpty { "5" }, user, pass, bool("udpOverTcp", "uot"))
                NodeType.HTTP -> Http(user, pass, get("host"), get("path"))
                NodeType.NAIVE -> Naive(get("username") ?: user, get("password") ?: pass, int("insecureConcurrency"),
                    bool("quic"), get("quicCongestionControl", "qcc"), bool("udpOverTcp", "uot"))
                NodeType.MASQUE -> Masque(get("profile") ?: "cloudflare", userInfo ?: get("privateKey").orEmpty(), get("publicKey").orEmpty(),
                    list("ip") + list("ipv6", "ip6"), list("remoteDNS"), get("host"), get("path"))
                NodeType.UNKNOWN -> throw IllegalArgumentException("UNSUPPORTED_PROTOCOL")
            }
        }
        val transport = when (protocol) {
            is Vless, is Vmess, is Trojan -> p.transport(protocol is Vmess)
            else -> null
        }
        val security = p.security(scheme)
        val extensions = p.extensions()
        val unsupported = p.unknown.keys.map(::keyOf).filter {
            it in blocked || (protocol is WireGuard && it in wireGuardExtensions)
        }
        return NodeSpec(endpoint, type, protocol, transport, security, OriginalConfig(format, original, p.unknown), unsupported, extensions)
    }
}

private val blocked = setOf("keyshare", "fragment", "fragmentfallbackdelay", "recordfragment", "maxidlesession",
    "mux", "multiplex", "detour", "dialerproxy", "encryption", "security", "type", "tls", "network", "plugin", "flow")
private val wireGuardExtensions = "jc jmin jmax s1 s2 s3 s4 h1 h2 h3 h4 i1 i2 i3 i4 i5 id headerprotectionkey contentpaddingaddition rekeyaftertime rekeytimeout rejectaftertime keepalivetimeout maxhandshakeattempts randomtrailers disablecookies persistentkeepaliveinterval ip".split(' ')
