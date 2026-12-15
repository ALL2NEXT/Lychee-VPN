package io.github.all2next.vpn.modules.subscription.importer

import io.github.all2next.vpn.shared.model.protocol.*
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.IDN
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import okio.ByteString.Companion.encodeUtf8

/** 提取结构化协议字段，分享时才编码 URI。 */
internal object StructuredInput {
    fun read(
        proxy: Map<String, Any?>,
        globalFingerprint: String? = null
    ): ProtocolInput? {
        val type = proxy.text("type")?.lowercase() ?: return null
        val server = proxy.text("server") ?: return null
        val port = proxy.int("port")?.takeIf { it in 1..65535 } ?: return null
        if (proxy.value("skip-cert-verify") != null && proxy.bool("skip-cert-verify") == null) return null
        if (proxy.value("tls") != null && proxy.bool("tls") == null) return null
        val name = proxy.text("name") ?: "$type $server:$port"

        if (proxy.value("dialer-proxy", "detour") != null) return null
        val input = when (type) {
            "socks", "socks5" -> buildInput(
                scheme = "socks5",
                userInfo = credentials(proxy.text("username"), proxy.text("password")),
                server = server,
                port = port.toString(),
                name = name
            )
            "socks4", "socks4a" -> buildInput(
                scheme = type,
                userInfo = credentials(proxy.text("username"), proxy.text("password")),
                server = server,
                port = port.toString(),
                name = name
            )
            "http" -> httpInput(proxy, server, port, name)
            "https" -> httpInput(proxy + ("tls" to true), server, port, name)
            "ss", "shadowsocks" -> shadowsocksInput(proxy, server, port, name)
            "vmess" -> vmessInput(proxy, server, port, name)
            "vless" -> vlessLikeInput("vless", proxy, server, port, name, globalFingerprint)
            "trojan" -> vlessLikeInput("trojan", proxy, server, port, name, globalFingerprint)
            "hysteria", "hy", "hysteria2", "hy2" -> hysteriaInput(type, proxy, server, port, name)
            "anytls" -> anyTlsInput(proxy, server, port, name)
            "tuic" -> tuicInput(proxy, server, port, name)
            "naive" -> naiveInput(proxy, server, port, name)
            "wireguard", "wg" -> wireGuardInput(proxy, server, port, name)
            "masque" -> masqueInput(proxy, server, port, name)
            else -> null
        } ?: return null
        val extra = mutableMapOf<String, String>()
        if (type == "tuic") {
            proxy.text("heartbeat-interval", "heartbeat")?.let { extra["heartbeat"] = it }
            proxy.bool("udp-over-stream", "udp_over_stream")?.let { extra["udpOverStream"] = it.toString() }
        }
        if (type == "naive") {
            proxy.bool("quic")?.let { extra["quic"] = it.toString() }
            proxy.text("insecure-concurrency", "insecure_concurrency")?.let { extra["insecure_concurrency"] = it }
            proxy.text("quic-congestion-control", "quic_congestion_control")?.let { extra["quic_congestion_control"] = it }
        }
        if (type in setOf("http", "https")) {
            proxy.text("path")?.let { extra["path"] = it }
            proxy.text("host")?.let { extra["host"] = it }
        }
        return input.copy(original = Gson().toJson(proxy), query = input.query + extra,
            username = proxy.text("username"), password = proxy.text("password"))
    }

    private fun httpInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput {
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        return buildInput(
            scheme = if (proxy.bool("tls") == true) "https" else "http",
            userInfo = credentials(proxy.text("username"), proxy.text("password")),
            server = server,
            port = port.toString(),
            query = query,
            name = name
        )
    }

    private fun shadowsocksInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val method = when (val cipher = proxy.text("cipher") ?: return null) {
            "dummy" -> "none"
            else -> cipher
        }
        val password = proxy.text("password") ?: return null
        val credentials = "$method:$password"
        val query = linkedMapOf<String, String>()

        proxy.text("plugin")?.let { plugin ->
            val options = proxy.map("plugin-opts")
            val normalizedPlugin = if (plugin == "obfs") "obfs-local" else plugin
            val optionParts = mutableListOf<String>()
            options?.forEach { (key, value) ->
                val optionValue = value.scalarText() ?: return@forEach
                when {
                    normalizedPlugin == "obfs-local" && key == "mode" -> optionParts += "obfs=$optionValue"
                    normalizedPlugin == "obfs-local" && key == "host" -> optionParts += "obfs-host=$optionValue"
                    key == "tls" && value.asBoolean() == true -> optionParts += "tls"
                    key == "mux" && value.asBoolean() == true -> optionParts += "mux=8"
                    else -> optionParts += "$key=$optionValue"
                }
            }
            query["plugin"] = buildString {
                append(normalizedPlugin)
                if (optionParts.isNotEmpty()) append(';').append(optionParts.joinToString(";"))
            }
        }
        if (proxy.bool("udp-over-tcp", "udp_over_tcp") == true) query["udp_over_tcp"] = "1"

        return buildInput(
            scheme = "ss",
            userInfo = credentials,
            server = server,
            port = port.toString(),
            query = query,
            name = name
        )
    }

    private fun vmessInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val uuid = proxy.text("uuid") ?: return null
        val transport = transport(proxy)
        val json = JsonObject().apply {
            addProperty("v", "2")
            addProperty("ps", name)
            addProperty("add", server)
            addProperty("port", port.toString())
            addProperty("id", uuid)
            addProperty("aid", proxy.int("alterId", "alter-id") ?: 0)
            addProperty("scy", proxy.text("cipher") ?: "auto")
            addProperty("net", transport.type)
            addProperty("type", "none")
            transport.path?.let { addProperty("path", it) }
            transport.hosts.takeIf { it.isNotEmpty() }?.let { hosts ->
                if (hosts.size == 1) addProperty("host", hosts.single())
                else add("host", JsonArray().apply { hosts.forEach(::add) })
            }
            transport.serviceName?.let { addProperty("serviceName", it) }
            transport.maxEarlyData?.let { addProperty("maxEarlyData", it) }
            transport.earlyDataHeaderName?.let { addProperty("earlyDataHeaderName", it) }
            transport.xhttpOptions?.let { add("xhttpOptions", Gson().toJsonTree(it)) }
            if (proxy.bool("tls") == true) addProperty("tls", "tls")
            proxy.text("sni", "servername")?.let { addProperty("sni", it) }
            proxy.stringList("alpn").takeIf { it.isNotEmpty() }?.let { values ->
                add("alpn", JsonArray().apply { values.forEach(::add) })
            }
            proxy.text("client-fingerprint")?.let { addProperty("fp", it) }
            if (proxy.bool("skip-cert-verify") == true) addProperty("allowInsecure", true)
            proxy.text("packet-encoding", "packet_encoding")?.let { addProperty("packetEncoding", it) }
            linkedMapOf<String, String>().also { applyTlsQuery(it, proxy) }
                .forEach { (key, value) -> addProperty(key, value) }
        }
        return ProtocolInput.vmess(json, json.toString(), SourceFormat.CLASH)
    }

    private fun vlessLikeInput(
        scheme: String,
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String,
        globalFingerprint: String?
    ): ProtocolInput? {
        val credential = if (scheme == "vless") proxy.text("uuid") else proxy.text("password")
        if (credential.isNullOrBlank()) return null
        val transport = transport(proxy)
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        val reality = proxy.map("reality-opts", "reality_opts")
        val security = when {
            reality != null -> "reality"
            proxy.bool("tls") == true || scheme == "trojan" -> "tls"
            else -> "none"
        }
        query["security"] = security
        proxy.text("flow")?.let { query["flow"] = it }
        proxy.text("encryption")?.let { query["encryption"] = it }
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.stringList("alpn").takeIf { it.isNotEmpty() }?.let { query["alpn"] = it.joinToString(",") }
        (proxy.text("client-fingerprint")
            ?: globalFingerprint?.takeIf { reality != null })
            ?.let { query["fp"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        (proxy.text("packet-encoding", "packet_encoding")
            ?: "xudp".takeIf { scheme == "vless" })
            ?.let { query["packetEncoding"] = it }
        reality?.text("public-key", "public_key")?.let { query["pbk"] = it }
        reality?.text("short-id", "short_id")?.let { query["sid"] = it }
        reality?.text("spider-x", "spiderX", "spx")?.let { query["spx"] = it }
        reality?.text("key_share", "key-share", "keyShare")?.let { query["key_share"] = it }
        applyTransportQuery(query, transport)

        return buildInput(
            scheme = scheme,
            userInfo = credential,
            server = server,
            port = port.toString(),
            query = query,
            name = name
        )
    }

    private fun hysteriaInput(
        type: String,
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val legacy = type == "hysteria" || type == "hy"
        val password = proxy.text("password", "auth-str", "auth_str", "auth")
        if (!legacy && password == null) return null
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.stringList("alpn").takeIf { it.isNotEmpty() }?.let { query["alpn"] = it.joinToString(",") }
        proxy.text("client-fingerprint")?.let { query["fp"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        proxy.text("auth_base64")?.let { query["authBase64"] = it }
        proxy.text("protocol")?.let { query["protocol"] = it }
        proxy.text("obfs")?.let { query["obfs"] = it }
        proxy.text("obfs-password", "obfs_password")
            ?.let { query["obfs-password"] = it }
        proxy.text("up", "up_mbps", "up-mbps")?.let { query["up"] = it }
        proxy.text("down", "down_mbps", "down-mbps")?.let { query["down"] = it }
        proxy.text("hop-interval", "hop_interval")?.let { query["hopInterval"] = it }
        val ports = proxy.text("ports")?.takeIf(String::isNotBlank) ?: port.toString()

        return buildInput(
            scheme = if (legacy) "hysteria" else "hysteria2",
            userInfo = password,
            server = server,
            port = ports,
            query = query,
            name = name
        )
    }

    private fun anyTlsInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val password = proxy.text("password") ?: return null
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.stringList("alpn").takeIf { it.isNotEmpty() }?.let { query["alpn"] = it.joinToString(",") }
        proxy.text("client-fingerprint")?.let { query["fp"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        listOf(
            "idle-session-check-interval" to "idle_session_check_interval",
            "idle-session-timeout" to "idle_session_timeout",
            "min-idle-session" to "min_idle_session",
            "max-idle-session" to "max_idle_session"
        ).forEach { (clashKey, uriKey) ->
            proxy.text(clashKey, uriKey)?.let { query[uriKey] = it }
        }
        return buildInput("anytls", password, server, port.toString(), query, name)
    }

    private fun tuicInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val uuid = proxy.text("uuid") ?: return null
        val password = proxy.text("password", "token")
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.stringList("alpn").takeIf { it.isNotEmpty() }?.let { query["alpn"] = it.joinToString(",") }
        proxy.text("client-fingerprint")?.let { query["fp"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        proxy.text("congestion-controller", "congestion_control")?.let { query["congestion_control"] = it }
        proxy.text("udp-relay-mode", "udp_relay_mode")?.let { query["udp_relay_mode"] = it }
        if (proxy.bool("reduce-rtt", "reduce_rtt") == true) query["reduce_rtt"] = "1"

        return buildInput(
            scheme = "tuic",
            userInfo = if (password.isNullOrEmpty()) uuid else "$uuid:$password",
            server = server,
            port = port.toString(),
            query = query,
            name = name
        )
    }

    private fun naiveInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val username = proxy.text("username") ?: return null
        val password = proxy.text("password") ?: return null
        val query = linkedMapOf<String, String>()
        applyTlsQuery(query, proxy)
        proxy.text("sni", "servername")?.let { query["sni"] = it }
        proxy.bool("skip-cert-verify")?.let { query["allowInsecure"] = if (it) "1" else "0" }
        return buildInput("naive+https", "$username:$password", server, port.toString(), query, name)
    }

    private fun wireGuardInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val privateKey = proxy.text("private-key", "private_key") ?: return null
        val publicKey = proxy.text("public-key", "public_key") ?: return null
        val query = linkedMapOf("publickey" to publicKey)
        proxy.text("pre-shared-key", "preshared-key", "pre_shared_key")
            ?.let { query["presharedkey"] = it }
        val addresses = buildList {
            addAll(proxy.stringList("ip", "address").filterNot {
                it.lowercase() in setOf("quic", "dns", "stun", "sip")
            })
            addAll(proxy.stringList("ipv6"))
        }
        if (addresses.isNotEmpty()) query["address"] = addresses.joinToString(",")
        proxy.int("mtu")?.let { query["mtu"] = it.toString() }
        proxy.stringList("reserved").takeIf { it.isNotEmpty() }
            ?.let { query["reserved"] = it.joinToString(",") }
        proxy.text("persistent_keepalive_interval", "persistent-keepalive-interval")
            ?.let { query["persistent_keepalive_interval"] = it }
        listOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4",
            "i1", "i2", "i3", "i4", "i5", "id", "header_protection_key",
            "content_padding_addition", "rekey_after_time", "rekey_timeout", "reject_after_time",
            "keepalive_timeout", "max_handshake_attempts", "random_trailers", "disable_cookies")
            .forEach { key -> proxy.text(key)?.let { query[key] = it } }
        proxy.text("ip")?.takeIf { it.lowercase() in setOf("quic", "dns", "stun", "sip") }
            ?.let { query["ip"] = it }
        return buildInput("wireguard", privateKey, server, port.toString(), query, name)
    }

    private fun masqueInput(
        proxy: Map<String, Any?>,
        server: String,
        port: Int,
        name: String
    ): ProtocolInput? {
        val profile = proxy.text("profile") ?: "cloudflare"
        val privateKey = proxy.text("private_key", "private-key")
        val publicKey = proxy.text("public_key", "public-key")
        val ip = proxy.text("ip")
        val ipv6 = proxy.text("ipv6")
        if (profile != "standard" && (privateKey.isNullOrBlank() || publicKey.isNullOrBlank())) return null
        if (ip.isNullOrBlank() && ipv6.isNullOrBlank()) return null
        val query = linkedMapOf<String, String>()
        query["profile"] = profile
        proxy.text("vhttp")?.let { query["vhttp"] = it }
        publicKey?.let { query["public_key"] = it }
        ip?.let { query["ip"] = it }
        ipv6?.let { query["ipv6"] = it }
        proxy.text("uri")?.let { query["uri"] = it }
        proxy.int("mtu")?.let { query["mtu"] = it.toString() }
        proxy.text("idle_timeout")?.let { query["idle_timeout"] = it }
        proxy.text("keep_alive_period")?.let { query["keep_alive_period"] = it }
        proxy.stringList("network_list").takeIf { it.isNotEmpty() }
            ?.let { query["network_list"] = it.joinToString(",") }
        applyTlsQuery(query, proxy)
        proxy.text("server_name", "sni")?.let { query["sni"] = it }
        return buildInput("masque", privateKey, server, port.toString(), query, name)
    }

    private data class Transport(
        val type: String,
        val path: String? = null,
        val hosts: List<String> = emptyList(),
        val serviceName: String? = null,
        val maxEarlyData: Int? = null,
        val earlyDataHeaderName: String? = null,
        val xhttpOptions: Map<String, Any?>? = null
    )

    private fun transport(proxy: Map<String, Any?>): Transport {
        val rawType = proxy.text("network")?.lowercase().orEmpty()
        val type = when (rawType) {
            "", "tcp", "raw", "none" -> "tcp"
            "h2" -> "http"
            "http-upgrade" -> "httpupgrade"
            else -> rawType
        }
        return when (type) {
            "ws" -> {
                val options = proxy.map("ws-opts", "ws_opts")
                if (options?.bool("v2ray-http-upgrade", "v2ray_http_upgrade") == true) {
                    return Transport(
                        type = "httpupgrade",
                        path = options.text("path") ?: "/",
                        hosts = headerValues(options.map("headers"), "Host")
                    )
                }
                Transport(
                    type = type,
                    path = options?.text("path") ?: "/",
                    hosts = headerValues(options?.map("headers"), "Host"),
                    maxEarlyData = options?.int("max-early-data", "max_early_data"),
                    earlyDataHeaderName = options?.text("early-data-header-name", "early_data_header_name")
                )
            }
            "grpc" -> {
                val options = proxy.map("grpc-opts", "grpc_opts")
                Transport(type = type, serviceName = options?.text("grpc-service-name", "service-name"))
            }
            "http" -> {
                val options = proxy.map("h2-opts", "h2_opts") ?: proxy.map("http-opts", "http_opts")
                Transport(
                    type = type,
                    path = options?.stringList("path")?.firstOrNull() ?: options?.text("path") ?: "/",
                    hosts = options?.stringList("host").orEmpty().ifEmpty {
                        headerValues(options?.map("headers"), "Host")
                    }
                )
            }
            "httpupgrade" -> {
                val options = proxy.map("http-upgrade-opts", "http_upgrade_opts")
                Transport(
                    type = type,
                    path = options?.text("path") ?: "/",
                    hosts = listOfNotNull(options?.text("host"))
                )
            }
            "xhttp" -> {
                val options = proxy.map("xhttp-opts", "xhttp_opts")
                Transport(type = type, path = options?.text("path"),
                    hosts = options?.stringList("host").orEmpty(),
                    xhttpOptions = options)
            }
            else -> Transport(type = type)
        }
    }

    private fun applyTransportQuery(query: MutableMap<String, String>, transport: Transport) {
        query["type"] = transport.type
        transport.path?.let { query["path"] = it }
        if (transport.hosts.isNotEmpty()) query["host"] = transport.hosts.joinToString(",")
        transport.serviceName?.let { query["serviceName"] = it }
        transport.maxEarlyData?.let { query["ed"] = it.toString() }
        transport.earlyDataHeaderName?.let { query["eh"] = it }
        transport.xhttpOptions?.let { query["xhttpOptions"] = Gson().toJson(it) }
    }

    private fun applyTlsQuery(query: MutableMap<String, String>, proxy: Map<String, Any?>) {
        proxy.map("ech-opts", "ech_opts")?.let { ech ->
            ech.bool("enable", "enabled")?.let { query["echEnabled"] = it.toString() }
            ech.text("config")?.let { query["echConfigList"] = it }
            ech.text("query-server-name", "query_server_name")?.let { query["echQueryServerName"] = it }
        }
        proxy.text("certificate", "cert")?.let { query["certificate"] = it }
        proxy.bool("fragment")?.let { query["fragment"] = it.toString() }
        proxy.text("fragment_fallback_delay", "fragment-fallback-delay")
            ?.let { query["fragment_fallback_delay"] = it }
        proxy.bool("record_fragment", "record-fragment")?.let { query["record_fragment"] = it.toString() }
        proxy.text("fingerprint", "pinSHA256", "pcs")?.let { query["pinSHA256"] = it }
        proxy.stringList("certificate-public-key-sha256", "certificate_public_key_sha256")
            .takeIf { it.isNotEmpty() }?.let { query["certificate_public_key_sha256"] = it.joinToString(",") }
        proxy.text("tls-min-version", "min-version", "min_version")?.let { query["minVersion"] = it }
        proxy.text("tls-max-version", "max-version", "max_version")?.let { query["maxVersion"] = it }
    }

    private fun headerValues(headers: Map<String, Any?>?, name: String): List<String> {
        val value = headers?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        return value.asStringList()
    }

    private fun credentials(username: String?, password: String?): String? {
        if (username.isNullOrEmpty()) return null
        return if (password.isNullOrEmpty()) username else "$username:$password"
    }

    private fun buildInput(
        scheme: String,
        userInfo: String? = null,
        server: String,
        port: String,
        query: Map<String, String> = emptyMap(),
        name: String
    ) = ProtocolInput(scheme, userInfo, server, port, query, name, SourceFormat.CLASH, "")

    fun export(input: ProtocolInput): String = with(input) {
        if (format == SourceFormat.URI) return original
        if (scheme == "vmess") {
            val payload = JsonParser.parseString(vmessPayload ?: original).asJsonObject
            query.forEach { (key, value) ->
                if (!payload.has(key) || payload.get(key).isJsonPrimitive && payload.get(key).asString != value) {
                    payload.addProperty(key, value)
                }
            }
            return "vmess://" + payload.toString().encodeUtf8().base64()
        }
        buildString {
            append(scheme).append("://")
            if (userInfo != null) {
                append(if (scheme == "ss") userInfo.encodeUtf8().base64Url().trimEnd('=') else if (
                    username != null && ':' in username && (scheme.startsWith("http") || scheme.startsWith("socks") || scheme.startsWith("naive"))
                ) encode(username) + ":" + encode(password.orEmpty()) else encode(userInfo))
                append('@')
            }
            append(normalizeHost(server)).append(':').append(port)
            if (query.isNotEmpty()) {
                append('?')
                append(query.entries.joinToString("&") { (key, value) -> encode(key) + "=" + encode(value) })
            }
            name?.let { append('#').append(encode(it)) }
        }
    }

    private fun normalizeHost(value: String): String {
        val host = value.trim().removePrefix("[").removeSuffix("]")
        return if (':' in host) "[$host]" else runCatching { IDN.toASCII(host) }.getOrDefault(host)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun Any?.asStringMap(): Map<String, Any?>? = (this as? Map<*, *>)
        ?.entries
        ?.associate { it.key.toString() to it.value }

    private fun Any?.scalarText(): String? = when (this) {
        null -> null
        is String -> trim().takeIf(String::isNotEmpty)
        is Number, is Boolean -> toString()
        else -> null
    }

    private fun Any?.asBoolean(): Boolean? = when (this) {
        is Boolean -> this
        is Number -> toInt() != 0
        is String -> when (trim().lowercase()) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> null
        }
        else -> null
    }

    private fun Any?.asStringList(): List<String> = when (this) {
        is List<*> -> mapNotNull { it.scalarText() }
        else -> scalarText()?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
    }

    private fun Map<String, Any?>.value(vararg keys: String): Any? {
        keys.forEach { key ->
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.let { return it.value }
        }
        return null
    }

    private fun Map<String, Any?>.text(vararg keys: String): String? = value(*keys).scalarText()

    private fun Map<String, Any?>.int(vararg keys: String): Int? =
        value(*keys)?.let { value ->
            when (value) {
                is Number -> value.toString().toIntOrNull()
                else -> value.scalarText()?.toIntOrNull()
            }
        }

    private fun Map<String, Any?>.bool(vararg keys: String): Boolean? = value(*keys).asBoolean()

    private fun Map<String, Any?>.map(vararg keys: String): Map<String, Any?>? =
        value(*keys).asStringMap()

    private fun Map<String, Any?>.stringList(vararg keys: String): List<String> =
        value(*keys).asStringList()


    fun addParameters(input: ProtocolInput, parameters: Map<String, String>): ProtocolInput =
        input.copy(query = input.query + parameters)
}
