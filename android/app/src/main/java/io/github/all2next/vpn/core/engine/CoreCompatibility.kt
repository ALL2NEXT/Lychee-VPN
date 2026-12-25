package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.shared.model.*
import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*

internal val ProxyCore.version: String get() = BuildConfig.SING_BOX_CORE_VERSION

internal data class CompatibilityResult(
    val version: String,
    val errors: List<ConfigIssue>,
    val warnings: List<ConfigIssue>
) {
    val supported get() = errors.isEmpty()
    fun reason() = "sing-box " + version + " " + errors.joinToString { it.code + "(" + it.field + ")" }
}

/** Static rejection only. Every remaining node still needs the installed runner's --check. */
internal object CoreCompatibility {
    private val singBoxFeatures = BuildConfig.SING_BOX_BUILD_TAGS.split(',').toSet()

    // 与 third_party/sing-box v1.15.0-beta.3 的 option.OutboundUTLSOptions 枚举保持一致。
    private val SING_BOX_FINGERPRINTS = setOf(
        "chrome_psk", "chrome_psk_shuffle", "chrome_padding_psk_shuffle", "chrome_pq", "chrome_pq_psk",
        "chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized"
    )

    fun evaluate(
        spec: NodeSpec,
        version: String = BuildConfig.SING_BOX_CORE_VERSION,
        features: Set<String> = singBoxFeatures
    ): CompatibilityResult {
        val errors = NodeValidator.errors(spec).map { ConfigIssue("INVALID_PARAMETER", it, "validation") }.toMutableList()
        val warnings = mutableListOf<ConfigIssue>()
        fun reject(field: String, code: String = "UNSUPPORTED_EXTENSION") { errors += ConfigIssue(code, field) }
        spec.unsupported.forEach { reject(it) }
        if (spec.source.unknown.isNotEmpty()) warnings += ConfigIssue("UNKNOWN_FIELDS", "source")
        val s = spec.security
        val t = spec.transport
        val p = spec.protocol
        if (version != BuildConfig.SING_BOX_CORE_VERSION) reject("version", "UNVERIFIED_CORE_VERSION")
        if (p is Vless && p.packetEncoding !in listOf(null, "xudp", "packetaddr")) reject("packetEncoding")
        if (p is Vmess && p.packetEncoding !in listOf(null, "xudp", "packetaddr")) reject("packetEncoding")
        if (t?.network == Network.KCP && (t.seed != null || t.header !in listOf(null, "none"))) reject("kcp.header/seed")
        if (t?.network == Network.QUIC && (t.key != null || t.quicSecurity !in listOf(null, "none") || t.header !in listOf(null, "none"))) reject("quic")
        if (t?.network == Network.TCP && t.header !in listOf(null, "none", "http")) reject("header")
        if (s.fingerprint != null && (p is Hysteria || p is Hysteria2 || p is Tuic || p is Naive)) warnings += ConfigIssue("UTLS_NOT_APPLICABLE", "fingerprint")
        if (p is Shadowsocks && p.method.startsWith("2022-") && p.method !in setOf(
                "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305"
            )) reject("method")
        if ((p is Hysteria || p is Hysteria2 || p is Tuic || t?.network == Network.QUIC) &&
            "with_quic" !in features) reject("with_quic")
        if (p is WireGuard && "with_wireguard" !in features) reject("with_wireguard")
        if (p is Naive && "with_naive_outbound" !in features) reject("with_naive_outbound")
        if ((s.reality != null || s.fingerprint != null) && "with_utls" !in features) reject("with_utls")
        if (spec.extensions.xrayMux != null) reject("xrayMux")
        if (spec.extensions.singBoxMux != null && p !is Vless && p !is Vmess && p !is Trojan && p !is Shadowsocks) reject("singBoxMux")
        if (p is Masque) {
            if (p.profile != null && !p.profile.equals("cloudflare", true)) reject("profile")
            if ("with_gvisor" !in features) reject("with_gvisor")
            if (s.alpn.isNotEmpty() && "h2" !in s.alpn) reject("masque.alpn")
            if (s.publicKeyPins.isNotEmpty() || s.insecure == true || s.ca != null) reject("masque.tls")
        }
        if (t?.network in listOf(Network.XHTTP, Network.KCP)) reject("network", "UNSUPPORTED_TRANSPORT")
        // sing-box 没有 Xray 的 TCP HTTP 伪装头，不能把 tcp+http 当成 HTTP/2 传输。
        if (t?.network == Network.TCP && t.header.equals("http", true)) reject("header", "UNSUPPORTED_TRANSPORT")
        if (t?.network == Network.QUIC && s.kind != Security.TLS) reject("quic.tls", "UNSUPPORTED_SECURITY")
        if (t?.authority != null || t?.mode == "multi") reject("grpc")
        if (t?.method != null && t.network != Network.HTTP) reject("method")
        if (t?.mode != null && t.network != Network.GRPC) reject("mode")
        if (t?.permit != null && t.network != Network.GRPC) reject("permitWithoutStream")
        if (t?.service != null && t.network != Network.GRPC) reject("serviceName")
        if (p is Vless && p.flow !in listOf(null, "xtls-rprx-vision")) reject("flow")
        if (p is Vless && p.encryption != null && !p.encryption.equals("none", true)) reject("encryption")
        if (p is Trojan && p.flow != null) reject("flow")
        if (p is Hysteria2 && p.udpIdle != null) reject("udpIdleTimeout")
        if (p is Shadowsocks && p.plugin != null && p.plugin !in setOf("obfs-local", "v2ray-plugin")) reject("plugin")
        if (s.kind != Security.NONE && s.fingerprint != null &&
            p !is Hysteria && p !is Hysteria2 && p !is Tuic && p !is Naive &&
            s.fingerprint !in SING_BOX_FINGERPRINTS) reject("fingerprint")
        if (s.ca != null && (s.publicKeyPins.isNotEmpty() || s.certificatePin != null)) reject("ca/pins")
        if (s.verifyName != null) reject("verifyName")
        if (s.reality?.spiderX != null) reject("spiderX")
        if (s.ech?.force != null) reject("echForceQuery")
        return CompatibilityResult(version, errors, warnings)
    }

    fun requireSupported(spec: NodeSpec) {
        val result = evaluate(spec)
        require(result.supported) { result.reason() }
    }
}
