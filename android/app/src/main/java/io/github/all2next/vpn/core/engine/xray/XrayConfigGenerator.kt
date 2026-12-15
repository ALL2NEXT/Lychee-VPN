package io.github.all2next.vpn.core.engine.xray

import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import io.github.all2next.vpn.core.engine.CoreCompatibility
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.DnsSettings
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.engine.CORE_TUN_INBOUND_TAG
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.core.platform.vpn.TunnelSpec

/** Builds a single-node native Xray configuration with a local probe/API entry. */
class XrayConfigGenerator {
    private val gson = Gson()

    fun generateTestConfig(
        node: Node,
        socksPort: Int = 20_800,
        hysteriaUpMbps: Int = 0,
        hysteriaDownMbps: Int = 0
    ): String = generateCoreConfig(
        node,
        LocalSocksEndpoint.unauthenticated(socksPort),
        hysteriaUpMbps,
        hysteriaDownMbps
    )

    internal fun generateCoreConfig(
        node: Node,
        endpoint: LocalSocksEndpoint,
        hysteriaUpMbps: Int = 0,
        hysteriaDownMbps: Int = 0,
        lanInbound: LanInboundSettings = LanInboundSettings(),
        coreTun: TunnelSpec? = null
    ): String {
        CoreCompatibility.requireSupported(node.spec, ProxyCore.XRAY)
        return gson.toJson(JsonObject().apply {
            add("log", JsonObject().apply { addProperty("loglevel", "warning") })
            add("inbounds", JsonArray().apply {
                add(createSocksInbound(endpoint))
                if (coreTun != null) add(createTunInbound(coreTun))
                if (lanInbound.enabled) add(createLanSocksInbound(lanInbound))
            })
            if (lanInbound.enabled || coreTun != null) {
                add("stats", JsonObject())
                add("policy", JsonObject().apply {
                    add("system", JsonObject().apply {
                        addProperty("statsInboundUplink", true)
                        addProperty("statsInboundDownlink", true)
                    })
                })
            }
            add("outbounds", JsonArray().apply {
                add(createNodeOutbound(node.spec, "proxy", hysteriaUpMbps, hysteriaDownMbps))
                add(JsonObject().apply {
                    addProperty("protocol", "freedom")
                    addProperty("tag", DIRECT_TAG)
                })
                add(JsonObject().apply {
                    addProperty("protocol", "blackhole")
                    addProperty("tag", BLOCK_TAG)
                })
            })
        })
    }

    private fun createSocksInbound(endpoint: LocalSocksEndpoint): JsonObject = JsonObject().apply {
        addProperty("listen", endpoint.address)
        addProperty("port", endpoint.port)
        addProperty("protocol", "socks")
        addProperty("tag", "internal-socks-in")
        add("settings", JsonObject().apply {
            val credentials = endpoint.credentials
            addProperty("auth", if (credentials == null) "noauth" else "password")
            credentials?.let {
                add("accounts", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("user", it.username)
                        addProperty("pass", it.password)
                    })
                })
            }
            addProperty("udp", true)
            addProperty("ip", "127.0.0.1")
        })
        add("sniffing", createSniffingConfig())
    }

    private fun createTunInbound(tunnel: TunnelSpec): JsonObject = JsonObject().apply {
        addProperty("protocol", "tun")
        addProperty("tag", CORE_TUN_INBOUND_TAG)
        add("settings", JsonObject().apply {
            addProperty("name", "xray-tun")
            addProperty("mtu", tunnel.mtu)
            add("gateway", JsonArray().apply { tunnel.addresses.forEach { add(it.cidr) } })
        })
        add("sniffing", createSniffingConfig())
    }

    /** 局域网入站直接进入当前 Xray 出站，不经过 Android VPN TUN。 */
    private fun createLanSocksInbound(settings: LanInboundSettings): JsonObject = JsonObject().apply {
        addProperty("listen", "0.0.0.0")
        addProperty("port", settings.port)
        addProperty("protocol", "socks")
        addProperty("tag", "lan-socks-in")
        add("settings", JsonObject().apply {
            addProperty("auth", if (settings.username.isNotBlank() && settings.password.isNotBlank()) "password" else "noauth")
            if (settings.username.isNotBlank() && settings.password.isNotBlank()) {
                add("accounts", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("user", settings.username)
                        addProperty("pass", settings.password)
                    })
                })
            }
            addProperty("udp", true)
            // 省略 ip，让 UDP 回复使用客户端实际连接的本机地址（Wi-Fi/热点）。
        })
        add("sniffing", createSniffingConfig())
    }

    private fun createSniffingConfig(): JsonObject = JsonObject().apply {
        addProperty("enabled", true)
        addProperty("routeOnly", true)
        add("destOverride", JsonArray().apply {
            add("http")
            add("tls")
            add("quic")
        })
    }

    private fun createNodeOutbound(spec: NodeSpec, tag: String, up: Int, down: Int): JsonObject {
        val p = spec.protocol
        if (p is Hysteria2) return hysteria(spec, p, tag, p.upMbps ?: up, p.downMbps ?: down)
        if (p is WireGuard) return wireGuard(spec, p, tag)
        if (p is Masque) return masque(spec, p, tag)

        val server = JsonObject().apply {
            addProperty("address", spec.endpoint.host)
            addProperty("port", spec.endpoint.port)
        }
        val settings = JsonObject()
        when (p) {
            is Vless, is Vmess -> {
                val user = JsonObject().apply {
                    if (p is Vless) {
                        addProperty("id", p.uuid)
                        addProperty("encryption", p.encryption ?: "none")
                        p.flow?.let { addProperty("flow", it) }
                    } else if (p is Vmess) {
                        addProperty("id", p.uuid)
                        addProperty("alterId", p.alterId ?: 0)
                        addProperty("security", p.cipher ?: "auto")
                    }
                }
                server.add("users", JsonArray().apply { add(user) })
                settings.add("vnext", JsonArray().apply { add(server) })
            }
            is Trojan, is Shadowsocks -> {
                if (p is Trojan) {
                    server.addProperty("password", p.password)
                    p.flow?.let { server.addProperty("flow", it) }
                } else if (p is Shadowsocks) {
                    server.addProperty("method", p.method)
                    server.addProperty("password", p.password)
                }
                settings.add("servers", JsonArray().apply { add(server) })
            }
            is Socks -> server.credentials(p.username, p.password)
            is Http -> server.credentials(p.username, p.password)
            else -> error("UNSUPPORTED_PROTOCOL")
        }
        return JsonObject().apply {
            addProperty("protocol", if (p is Shadowsocks) "shadowsocks" else spec.type.protocol)
            addProperty("tag", tag)
            add("settings", if (p is Socks || p is Http) server else settings)
            if (spec.transport != null || spec.security.kind != Security.NONE) add("streamSettings", stream(spec))
            val mux = spec.extensions.xrayMux
            if (spec.transport != null || mux != null) add("mux", JsonObject().apply {
                addProperty("enabled", mux != null)
                mux?.concurrency?.let { addProperty("concurrency", it) }
                mux?.xudpConcurrency?.let { addProperty("xudpConcurrency", it) }
                mux?.xudpProxyUDP443?.let { addProperty("xudpProxyUDP443", it) }
            })
        }
    }

    private fun JsonObject.credentials(user: String?, pass: String?) {
        user?.let { addProperty("user", it) }
        pass?.let { addProperty("pass", it) }
    }

    private fun hysteria(spec: NodeSpec, p: Hysteria2, tag: String, hysteriaUpMbps: Int, hysteriaDownMbps: Int): JsonObject {
        val password = p.password
        val portSpec = p.ports.joinToString(",")
        val hasPortHopping = portSpec.contains(',') || portSpec.contains('-')
        val obfsType = p.obfs
        val obfsPassword = p.obfsPassword
        return JsonObject().apply {
            addProperty("protocol", "hysteria")
            addProperty("tag", tag)
            add("settings", JsonObject().apply {
                addProperty("version", 2)
                addProperty("address", spec.endpoint.host)
                addProperty("port", spec.endpoint.port)
            })
            add("streamSettings", JsonObject().apply {
                addProperty("network", "hysteria")
                addProperty("security", "tls")
                add("tlsSettings", tls(spec, spec.endpoint.host, listOf("h3")))
                add("hysteriaSettings", JsonObject().apply {
                    addProperty("version", 2)
                    addProperty("auth", password)
                    p.udpIdle?.let { addProperty("udpIdleTimeout", it.seconds()) }
                })

                val needsQuicParams = hysteriaUpMbps > 0 || hysteriaDownMbps > 0 || hasPortHopping
                if (!obfsType.isNullOrBlank() || needsQuicParams) {
                    add("finalmask", JsonObject().apply {
                        if (!obfsType.isNullOrBlank()) {
                            add("udp", JsonArray().apply {
                                add(JsonObject().apply {
                                    addProperty("type", "salamander")
                                    add("settings", JsonObject().apply {
                                        addProperty("password", obfsPassword)
                                    })
                                })
                            })
                        }
                        if (needsQuicParams) {
                            add("quicParams", JsonObject().apply {
                                if (hysteriaUpMbps > 0 || hysteriaDownMbps > 0) {
                                    addProperty("congestion", "brutal")
                                    if (hysteriaUpMbps > 0) {
                                        addProperty("brutalUp", "$hysteriaUpMbps mbps")
                                    }
                                    if (hysteriaDownMbps > 0) {
                                        addProperty("brutalDown", "$hysteriaDownMbps mbps")
                                    }
                                }
                                if (hasPortHopping) {
                                    add("udpHop", JsonObject().apply {
                                        addProperty("ports", portSpec)
                                        addProperty("interval", p.hop?.seconds() ?: 30L)
                                    })
                                }
                            })
                        }
                    })
                }
            })
            add("mux", JsonObject().apply { addProperty("enabled", false) })
        }
    }

    private fun wireGuard(spec: NodeSpec, p: WireGuard, tag: String): JsonObject {
        val secretKey = p.privateKey
        val publicKey = p.publicKey
        val addresses = p.addresses.ifEmpty { listOf("10.0.0.2/32") }
        return JsonObject().apply {
            addProperty("protocol", "wireguard")
            addProperty("tag", tag)
            add("settings", JsonObject().apply {
                addProperty("secretKey", secretKey)
                add("address", JsonArray().apply { addresses.forEach(::add) })
                addProperty("noKernelTun", true)
                p.mtu?.let { addProperty("mtu", it) }
                p.workers?.let { addProperty("workers", it) }
                p.reserved?.let { reserved ->
                    add("reserved", JsonArray().apply { reserved.forEach(::add) })
                }
                add("peers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("publicKey", publicKey)
                        p.preShared
                            ?.let { addProperty("preSharedKey", it) }
                        addProperty("endpoint", formatEndpoint(spec.endpoint.host, spec.endpoint.port))
                        p.keepalive
                            ?.takeIf { it >= 0 }
                            ?.let { addProperty("keepAlive", it) }
                        p.allowed
                            .takeIf(List<String>::isNotEmpty)
                            ?.let { allowed ->
                                add("allowedIPs", JsonArray().apply { allowed.forEach(::add) })
                            }
                    })
                })
            })
        }
    }

    private fun masque(spec: NodeSpec, p: Masque, tag: String): JsonObject {
        val privateKey = p.privateKey
        val publicKey = p.publicKey
        val addresses = p.addresses
        val tlsSettings = tls(spec, DEFAULT_MASQUE_SNI)
        val remoteDns = p.dns
        return JsonObject().apply {
            addProperty("protocol", "masque")
            addProperty("tag", tag)
            add("settings", JsonObject().apply {
                addProperty("address", spec.endpoint.host)
                addProperty("port", spec.endpoint.port)
                if (remoteDns.isNotEmpty()) {
                    add("remoteDNS", JsonArray().apply { remoteDns.forEach(::add) })
                }
            })
            add("streamSettings", JsonObject().apply {
                addProperty("network", "masque")
                addProperty("security", "tls")
                add("tlsSettings", tlsSettings)
                add("masqueSettings", JsonObject().apply {
                    p.host?.let { addProperty("host", it) }
                    p.path?.let { addProperty("path", it) }
                    add("warp", JsonObject().apply {
                        addProperty("privateKey", privateKey)
                        addProperty("publicKey", publicKey)
                        add("address", JsonArray().apply { addresses.forEach(::add) })
                    })
                })
            })
        }
    }

    private fun formatEndpoint(server: String, port: Int) = if (':' in server) "[$server]:$port" else "$server:$port"

    private fun tls(spec: NodeSpec, server: String, defaults: List<String> = emptyList()) = JsonObject().apply {
        val s = spec.security
        val name = s.sni ?: spec.transport?.hosts?.firstOrNull() ?: server
        addProperty("serverName", name)
        val alpn = s.alpn.ifEmpty { defaults }
        if (alpn.isNotEmpty()) add("alpn", JsonArray().apply { alpn.forEach(::add) })
        s.fingerprint?.let { addProperty("fingerprint", it) }
        s.certificatePin?.let { addProperty("pinnedPeerCertSha256", it) }
        s.verifyName?.let { addProperty("verifyPeerCertByName", it) }
        s.minVersion?.let { addProperty("minVersion", it) }
        s.maxVersion?.let { addProperty("maxVersion", it) }
        s.ech?.let { ech ->
            val query = ech.queryServerName ?: name
            val dns = ech.dnsServer ?: DnsSettings.DEFAULT_DIRECT_DNS
            addProperty("echConfigList", ech.config ?: "$query+$dns")
            ech.force?.let { addProperty("echForceQuery", it) }
        }
    }

    private fun stream(spec: NodeSpec) = JsonObject().apply {
        val t = spec.transport
        val network = t?.network ?: Network.TCP
        addProperty("network", network.name.lowercase())
        val host = t?.hosts?.firstOrNull()
        val path = t?.path ?: "/"
        when (network) {
            Network.TCP -> add("tcpSettings", createTcpSettings(t?.header ?: "none", t?.hosts.orEmpty().joinToString(","), path))
            Network.WS, Network.HTTPUPGRADE, Network.XHTTP -> add(network.name.lowercase() + "Settings", JsonObject().apply {
                val early = t?.earlyData?.takeIf { it > 0 }
                val separator = if ('?' in path) "&" else "?"
                addProperty("path", if (early != null) path + separator + "ed=" + early else path)
                host?.let { addProperty("host", it) }
                if (network == Network.XHTTP) {
                    t?.mode?.let { addProperty("mode", it) }
                    t?.xrayExtra?.let { add("extra", JsonParser.parseString(it)) }
                }
            })
            Network.GRPC -> add("grpcSettings", JsonObject().apply {
                addProperty("serviceName", t?.service ?: path.removePrefix("/"))
                t?.authority?.let { addProperty("authority", it) }
                addProperty("multiMode", t?.mode == "multi")
                t?.idle?.let { addProperty("idle_timeout", it.seconds()) }
                t?.ping?.let { addProperty("health_check_timeout", it.seconds()) }
                t?.permit?.let { addProperty("permit_without_stream", it) }
            })
            Network.KCP -> add("kcpSettings", JsonObject().apply {
                t?.header?.let { add("header", JsonObject().apply { addProperty("type", it) }) }
                t?.seed?.let { addProperty("seed", it) }
            })
            else -> error("UNSUPPORTED_TRANSPORT")
        }
        val s = spec.security
        when (s.kind) {
            Security.TLS -> {
                addProperty("security", "tls")
                add("tlsSettings", tls(spec, spec.endpoint.host))
            }
            Security.REALITY -> {
                val r = requireNotNull(s.reality)
                addProperty("security", "reality")
                add("realitySettings", JsonObject().apply {
                    addProperty("serverName", s.sni ?: spec.endpoint.host)
                    addProperty("fingerprint", s.fingerprint ?: "chrome")
                    addProperty("publicKey", r.publicKey)
                    r.shortId?.let { addProperty("shortId", it) }
                    r.spiderX?.let { addProperty("spiderX", it) }
                })
            }
            Security.NONE -> Unit
        }
    }

    private fun createTcpSettings(headerType: String, host: String, path: String): JsonObject =
        JsonObject().apply {
            add("header", JsonObject().apply {
                if (headerType.equals("http", true)) {
                    addProperty("type", "http")
                    add("request", JsonObject().apply {
                        add("path", JsonArray().apply {
                            path.split(',').ifEmpty { listOf("/") }.forEach { add(it) }
                        })
                        add("headers", JsonObject().apply {
                            val hosts = host.split(',').filter(String::isNotEmpty)
                            if (hosts.isNotEmpty()) {
                                add("Host", JsonArray().apply { hosts.forEach { add(it) } })
                            }
                        })
                    })
                } else {
                    addProperty("type", "none")
                }
            })
        }

    companion object {
        val XRAY_SUPPORTED_TYPES: Set<NodeType> = ProtocolCoreSettings.XRAY_CAPABLE_PROTOCOLS.toSet()
        private const val DEFAULT_MASQUE_SNI = "www.cloudflare.com"
        private const val DIRECT_TAG = "direct"
        private const val BLOCK_TAG = "block"
    }
}
