package io.github.all2next.vpn.core.engine.singbox

import okio.ByteString.Companion.decodeBase64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import io.github.all2next.vpn.core.engine.CoreCompatibility
import io.github.all2next.vpn.shared.model.ProxyCore

internal class SingBoxOutboundBuilder {
    internal fun createOutbounds(
        nodes: List<Node>,
        selectedNodeId: String?,
        hysteriaUpMbps: Int,
        hysteriaDownMbps: Int
    ): JsonArray {
        val outbounds = JsonArray()

        // 核心只保留手动选择器；备用节点由服务在主节点超时时按需预检。
        val selectorGroup = JsonObject().apply {
            addProperty("type", "selector")
            addProperty("tag", "proxy")
            val outboundTags = JsonArray()
            nodes.forEach { outboundTags.add(it.id) } // 添加所有节点ID
            add("outbounds", outboundTags)

            // 连接指定节点时默认使用该节点；没有指定节点时回退到列表第一个节点。
            val defaultNodeId = selectedNodeId?.takeIf { id -> nodes.any { it.id == id } } ?: nodes.first().id
            addProperty("default", defaultNodeId)
        }
        outbounds.add(selectorGroup)

        // 2. 各节点独立出站
        nodes.forEach { node ->
            outbounds.add(createNodeOutbound(node, node.id, hysteriaUpMbps, hysteriaDownMbps))
        }

        // 3. 其他出站（直连、阻断和 DNS）
        outbounds.add(JsonObject().apply {
            addProperty("type", "direct")
            addProperty("tag", "direct")
        })

        outbounds.add(JsonObject().apply {
            addProperty("type", "block")
            addProperty("tag", "block")
        })

        return outbounds
    }

    internal fun createNodeOutbound(
        node: Node,
        tag: String,
        hysteriaUpMbps: Int = AppConfig.HYSTERIA_UP_MBPS,
        hysteriaDownMbps: Int = AppConfig.HYSTERIA_DOWN_MBPS
    ): JsonObject {
        val spec = node.spec
        CoreCompatibility.requireSupported(spec, ProxyCore.SING_BOX)
        return outbound(spec, hysteriaUpMbps, hysteriaDownMbps).apply { addProperty("tag", tag) }
    }

    internal fun completeConfig(config: JsonObject, nodes: List<Node>): JsonObject {
        val outbounds = config.getAsJsonArray("outbounds") ?: return config
        // Both endpoint types retain their original tags for selectors and routes.
        val endpoints = JsonArray()
        outbounds.filter { it.asJsonObject.get("type")?.asString in setOf("wireguard", "masque-client") }
            .forEach { endpoints.add(it) }
        if (endpoints.size() > 0) {
            endpoints.forEach { outbounds.remove(it) }
            config.add("endpoints", endpoints)
        }

        val dns = config.getAsJsonObject("dns") ?: return config
        val rules = dns.getAsJsonArray("rules") ?: JsonArray()
        val bootstrapRules = JsonArray()
        outbounds.forEachIndexed { index, element ->
            val outbound = element.asJsonObject
            val tls = outbound.getAsJsonObject("tls") ?: return@forEachIndexed
            val ech = tls.getAsJsonObject("ech") ?: return@forEachIndexed
            if (ech.has("config")) return@forEachIndexed
            val node = nodes.firstOrNull { it.id == outbound.get("tag")?.asString }
                ?: nodes.singleOrNull() ?: return@forEachIndexed
            val options = node.spec.security.ech ?: return@forEachIndexed
            val domain = options.queryServerName ?: tls.get("server_name").asString
            val serverTag = options.dnsServer?.let { address ->
                val tag = "dns-ech-$index"
                dns.getAsJsonArray("servers").addDnsServer(
                    address, tag, null, "dns-local", "prefer_ipv4"
                )
                tag
            } ?: "dns-direct"
            // ECH has to be obtained before the proxy TLS handshake. Routing
            // this HTTPS query through dns-remote (detour=proxy) deadlocks it.
            bootstrapRules.add(JsonObject().apply {
                add("domain", JsonArray().apply { add(domain) })
                addProperty("server", serverTag)
            })
        }
        rules.forEach { bootstrapRules.add(it) }
        dns.add("rules", bootstrapRules)
        return config
    }

    private fun outbound(spec: NodeSpec, up: Int, down: Int) = JsonObject().apply {
        val p = spec.protocol
        val endpoint = spec.endpoint
        addProperty("type", if (p is Shadowsocks) "shadowsocks" else spec.type.protocol)
        if (p !is WireGuard) {
            addProperty("server", endpoint.host)
            val ports = when (p) {
                is Hysteria -> p.ports
                is Hysteria2 -> p.ports
                else -> emptyList()
            }
            if (ports.size > 1 || ports.singleOrNull()?.contains('-') == true) {
                add("server_ports", array(ports.map { port ->
                    // sing-box 要求跳端口列表中的每一项都包含起止端口。
                    if ('-' in port) port.replace('-', ':') else "$port:$port"
                }))
            } else addProperty("server_port", ports.singleOrNull()?.toInt() ?: endpoint.port)
        }
        when (p) {
            is Vless -> {
                addProperty("uuid", p.uuid)
                p.flow?.let { addProperty("flow", it) }
                p.packetEncoding?.let { addProperty("packet_encoding", it) }
            }
            is Vmess -> {
                addProperty("uuid", p.uuid)
                addProperty("alter_id", p.alterId ?: 0)
                addProperty("security", p.cipher ?: "auto")
                p.padding?.let { addProperty("global_padding", it) }
                p.authenticatedLength?.let { addProperty("authenticated_length", it) }
                p.packetEncoding?.let { addProperty("packet_encoding", it) }
            }
            is Trojan -> addProperty("password", p.password)
            is Hysteria -> {
                p.auth?.let { addProperty("auth_str", it) }
                p.authBase64?.let { addProperty("auth", it) }
                p.hop?.let { addProperty("hop_interval", it.config()) }
                (p.upMbps ?: up).takeIf { it > 0 }?.let { addProperty("up_mbps", it) }
                (p.downMbps ?: down).takeIf { it > 0 }?.let { addProperty("down_mbps", it) }
                p.network?.let { addProperty("network", it) }
                p.obfs?.let { addProperty("obfs", it) }
            }
            is Hysteria2 -> {
                addProperty("password", p.password)
                p.hop?.let { addProperty("hop_interval", it.config()) }
                (p.upMbps ?: up).takeIf { it > 0 }?.let { addProperty("up_mbps", it) }
                (p.downMbps ?: down).takeIf { it > 0 }?.let { addProperty("down_mbps", it) }
                p.network?.let { addProperty("network", it) }
                p.obfs?.let {
                    add("obfs", JsonObject().apply {
                        addProperty("type", it)
                        addProperty("password", p.obfsPassword)
                    })
                }
            }
            is AnyTls -> {
                addProperty("password", p.password)
                p.checkInterval?.let { addProperty("idle_session_check_interval", it.config()) }
                p.timeout?.let { addProperty("idle_session_timeout", it.config()) }
                p.minIdle?.let { addProperty("min_idle_session", it) }
            }
            is Tuic -> {
                addProperty("uuid", p.uuid)
                p.password?.let { addProperty("password", it) }
                p.congestion?.let { addProperty("congestion_control", it) }
                p.relay?.let { addProperty("udp_relay_mode", it) }
                p.network?.let { addProperty("network", it) }
                p.heartbeat?.let { addProperty("heartbeat", it.config()) }
                p.zeroRtt?.let { addProperty("zero_rtt_handshake", it) }
                p.udpStream?.let { addProperty("udp_over_stream", it) }
            }
            is Naive -> {
                credentials(p.username, p.password)
                p.concurrency?.let { addProperty("insecure_concurrency", it) }
                p.congestion?.let { addProperty("quic_congestion_control", it) }
                p.quic?.let { addProperty("quic", it) }
                p.udpOverTcp?.let { addProperty("udp_over_tcp", it) }
            }
            is WireGuard -> {
                addProperty("private_key", p.privateKey)
                add("address", array(p.addresses.ifEmpty { listOf("10.0.0.2/32") }))
                p.mtu?.let { addProperty("mtu", it) }
                p.workers?.let { addProperty("workers", it) }
                add("peers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("address", endpoint.host)
                        addProperty("port", endpoint.port)
                        addProperty("public_key", p.publicKey)
                        p.preShared?.let { addProperty("pre_shared_key", it) }
                        add("allowed_ips", array(p.allowed.ifEmpty { listOf("0.0.0.0/0", "::/0") }))
                        p.reserved?.let { bytes -> add("reserved", JsonArray().apply { bytes.forEach(::add) }) }
                        p.keepalive?.let { addProperty("persistent_keepalive_interval", it) }
                    })
                })
            }
            is Shadowsocks -> {
                addProperty("method", p.method)
                addProperty("password", p.password)
                p.network?.let { addProperty("network", it) }
                p.udpOverTcp?.let { addProperty("udp_over_tcp", it) }
                p.plugin?.let { addProperty("plugin", it) }
                p.pluginOptions?.let { addProperty("plugin_opts", it) }
            }
            is Socks -> {
                credentials(p.username, p.password)
                addProperty("version", p.version)
                p.udpOverTcp?.let { addProperty("udp_over_tcp", it) }
            }
            is Http -> {
                credentials(p.username, p.password)
                p.path?.let { addProperty("path", it) }
                p.host?.let { add("headers", JsonObject().apply { addProperty("Host", it) }) }
            }
            is Masque -> {
                addProperty("type", "masque-client")
                addProperty("on_demand", true)
                add("address", array(p.addresses.map {
                    when {
                        '/' in it -> it
                        ':' in it -> "$it/128"
                        else -> "$it/32"
                    }
                }))
                // WARP uses plain HTTP/2 CONNECT and capsules without a context ID.
                addProperty("version", 2)
                addProperty("http2_connect_mode", "plain")
                addProperty("capsule_include_context_id", false)
                addProperty("path", p.path ?: "/")
                add("headers", JsonObject().apply {
                    val host = p.host ?: "cloudflareaccess.com"
                    addProperty("Host", if (':' in host) host else "$host:443")
                    addProperty("Cf-Connect-Proto", "cf-connect-ip")
                    addProperty("Pq-Enabled", "false")
                })
            }
        }
        spec.extensions.singBoxMux?.let { mux ->
            add("multiplex", JsonObject().apply {
                addProperty("enabled", true)
                mux.protocol?.let { addProperty("protocol", it) }
                mux.maxConnections?.let { addProperty("max_connections", it) }
                mux.minStreams?.let { addProperty("min_streams", it) }
                mux.maxStreams?.let { addProperty("max_streams", it) }
                mux.padding?.let { addProperty("padding", it) }
            })
        }
        if (spec.security.kind != Security.NONE) add("tls", tls(spec))
        spec.transport?.let { transport(it) }?.let { add("transport", it) }
    }

    private fun array(values: List<String>) = JsonArray().apply { values.forEach(::add) }

    private fun JsonObject.credentials(user: String?, pass: String?) {
        user?.let { addProperty("username", it) }
        pass?.let { addProperty("password", it) }
    }

    private fun tls(spec: NodeSpec) = JsonObject().apply {
        val s = spec.security
        addProperty("enabled", true)
        addProperty("server_name", s.sni ?: spec.transport?.hosts?.firstOrNull() ?: spec.endpoint.host)
        addProperty("insecure", s.insecure ?: false)
        if (s.alpn.isNotEmpty()) add("alpn", array(s.alpn))
        if (spec.protocol !is Hysteria && spec.protocol !is Hysteria2 && spec.protocol !is Tuic && spec.protocol !is Naive &&
            (s.fingerprint != null || s.reality != null)) {
            add("utls", JsonObject().apply {
                addProperty("enabled", true)
                addProperty("fingerprint", s.fingerprint ?: "chrome")
            })
        }
        val warp = spec.protocol as? Masque
        if (warp != null) {
            val key = requireNotNull(warp.privateKey.decodeBase64()) { "Invalid WARP private key" }
            val peer = requireNotNull(warp.publicKey.decodeBase64()) { "Invalid WARP public key" }
            addProperty("server_name", s.sni ?: "www.cloudflare.com")
            add("alpn", array(listOf("h2")))
            addProperty("client_key", "-----BEGIN PRIVATE KEY-----\n${key.base64()}\n-----END PRIVATE KEY-----")
            add("certificate_public_key_sha256", array(listOf(peer.sha256().base64())))
        }
        s.ca?.let { addProperty("certificate", it) }
        if (s.publicKeyPins.isNotEmpty()) add("certificate_public_key_sha256", array(s.publicKeyPins))
        s.minVersion?.let { addProperty("min_version", it) }
        s.maxVersion?.let { addProperty("max_version", it) }
        s.reality?.let {
            add("reality", JsonObject().apply {
                addProperty("enabled", true)
                addProperty("public_key", it.publicKey)
                addProperty("short_id", it.shortId.orEmpty())
            })
        }
        s.ech?.let { ech ->
            add("ech", JsonObject().apply {
                addProperty("enabled", true)
                ech.config?.let { add("config", array(listOf("-----BEGIN ECH CONFIGS-----") +
                    it.chunked(64) + "-----END ECH CONFIGS-----")) }
                ech.queryServerName?.let { addProperty("query_server_name", it) }
            })
        }
    }

    private fun transport(t: TransportOptions): JsonObject? {
        val network = if (t.network == Network.TCP && t.header == "http") Network.HTTP else t.network
        if (network == Network.TCP) return null
        return JsonObject().apply {
            addProperty("type", network.name.lowercase())
            val path = t.path ?: "/"
            when (network) {
                Network.WS -> {
                    addProperty("path", path)
                    t.hosts.firstOrNull()?.let { add("headers", JsonObject().apply { addProperty("Host", it) }) }
                    t.earlyData?.let { addProperty("max_early_data", it) }
                    t.earlyHeader?.let { addProperty("early_data_header_name", it) }
                }
                Network.GRPC -> {
                    addProperty("service_name", t.service ?: t.path.orEmpty().removePrefix("/"))
                    t.permit?.let { addProperty("permit_without_stream", it) }
                }
                Network.HTTP -> {
                    addProperty("path", path)
                    if (t.hosts.isNotEmpty()) add("host", array(t.hosts))
                    t.method?.let { addProperty("method", it) }
                }
                Network.HTTPUPGRADE -> {
                    addProperty("path", path)
                    t.hosts.firstOrNull()?.let { addProperty("host", it) }
                }
                Network.QUIC -> Unit
                else -> error("UNSUPPORTED_TRANSPORT")
            }
            t.idle?.let { addProperty("idle_timeout", it.config()) }
            t.ping?.let { addProperty("ping_timeout", it.config()) }
        }
    }
}

private fun JsonArray.addDnsServer(
    address: String,
    tag: String,
    detour: String?,
    domainResolver: String,
    serverAddressStrategy: String
) {
    val uri = runCatching {
        java.net.URI(if (address.contains("://")) address else "udp://$address")
    }.getOrNull() ?: java.net.URI("udp://${AppConfig.VPN_DNS_CHINA}")
    val scheme = uri.scheme?.lowercase() ?: "udp"
    val type = when (scheme) {
        "https" -> "https"
        "tls" -> "tls"
        "tcp", "h2c" -> "tcp"
        else -> "udp"
    }
    val server = uri.host ?: address.substringBefore(':')
    val defaultPort = when (type) {
        "https" -> 443
        "tls" -> 853
        else -> 53
    }
    val port = if (uri.port > 0) uri.port else defaultPort
    add(JsonObject().apply {
        addProperty("type", type)
        addProperty("tag", tag)
        addProperty("server", server)
        addProperty("server_port", port)
        detour?.let { addProperty("detour", it) }
        add("domain_resolver", JsonObject().apply {
            addProperty("server", domainResolver)
            addProperty("strategy", serverAddressStrategy)
        })
        if (type == "https") {
            addProperty("path", uri.path?.takeIf(String::isNotBlank) ?: "/dns-query")
        }
    })
}
