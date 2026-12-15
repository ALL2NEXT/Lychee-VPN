package io.github.all2next.vpn.modules.subscription.importer

import io.github.all2next.vpn.shared.model.protocol.*
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 从 sing-box / Xray 配置、出站对象或对象数组中提取真实代理节点。 */
internal object JsonSubscriptionParser {
    fun inputs(content: String, unsupported: (String) -> Unit = {}): List<ProtocolInput>? {
        if (!content.trimStart().let { it.startsWith("{") || it.startsWith("[") }) return null
        val root = runCatching { JsonParser.parseString(content) }.getOrNull() ?: return emptyList()
        return extract(root, unsupported)
    }

    private fun extract(value: JsonElement, unsupported: (String) -> Unit): List<ProtocolInput> {
        if (value.isJsonArray) return value.asJsonArray.flatMap { extract(it, unsupported) }
        if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
            val nested = runCatching { objectValue(value.asString) }.getOrNull() ?: return emptyList()
            return extract(nested, unsupported)
        }
        if (!value.isJsonObject) return emptyList()
        val json = value.asJsonObject
        if (json.has("detour") || json.has("proxySettings") || json.has("dialer-proxy") ||
            json.obj("streamSettings")?.obj("sockopt")?.has("dialerProxy") == true ||
            json.objects("peers").size > 1 || json.obj("settings")?.objects("peers").orEmpty().size > 1
        ) {
            unsupported("outbound.reference")
            return emptyList()
        }
        if (json.has("outbounds") || json.has("endpoints")) {
            return json.objects("outbounds").flatMap { extract(it, unsupported) } +
                json.objects("endpoints").flatMap { extract(it, unsupported) }
        }
        if (json.has("proxies")) {
            return json.objects("proxies").mapNotNull {
                StructuredInput.read(it.toMap())
            }
        }
        if (json.has("type") && json.has("server") && json.has("port") && !json.has("server_port")) {
            return listOfNotNull(StructuredInput.read(json.toMap()))
        }
        // 也接受分享 URI 内部使用的原始 VMess JSON。
        if (json.has("add") && json.has("id")) {
            return listOfNotNull(runCatching { ProtocolInput.vmess(json, json.toString(), SourceFormat.VMESS) }.getOrNull())
        }
        val stream = json.obj("streamSettings")
        val tls = stream?.obj("tlsSettings")
        if (tls?.has("certificates") == true || tls?.boolean("disableSystemRoot") == true ||
            json.obj("tls")?.has("certificate_path") == true || json.obj("tls")?.has("client_key") == true ||
            json.has("bind_interface") || json.has("routing_mark") ||
            stream?.text("security")?.lowercase()?.let { it !in setOf("tls", "none", "reality") } == true) {
            unsupported("outbound.security")
            return emptyList()
        }
        return runCatching {
            when {
                json.has("protocol") -> xray(json)
                json.has("type") -> singBox(json)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    private fun singBox(outbound: JsonObject): List<ProtocolInput> {
        val type = when (outbound.text("type")?.lowercase()) {
            "shadowsocks" -> "ss"
            "socks" -> when (outbound.text("version")) {
                "4" -> "socks4"
                "4a" -> "socks4a"
                else -> "socks5"
            }
            else -> outbound.text("type")?.lowercase()
        } ?: return emptyList()
        val proxy = mutableMapOf<String, Any?>("type" to type, "name" to name(outbound, type))
        outbound.copyTo(proxy,
            "server" to "server", "server_port" to "port",
            "uuid" to "uuid", "password" to "password", "username" to "username",
            "encryption" to "encryption",
            "method" to "cipher", "security" to "cipher", "alter_id" to "alterId",
            "flow" to "flow", "packet_encoding" to "packet-encoding",
            "congestion_control" to "congestion_control", "udp_relay_mode" to "udp_relay_mode",
            "zero_rtt_handshake" to "reduce-rtt", "mtu" to "mtu",
            "up_mbps" to "up", "down_mbps" to "down", "idle_session_check_interval" to "idle-session-check-interval",
            "idle_session_timeout" to "idle-session-timeout", "min_idle_session" to "min-idle-session"
        )
        if (type == "hysteria") {
            outbound.copyTo(proxy, "auth_str" to "auth-str", "auth" to "auth_base64", "obfs" to "obfs",
                "up" to "up", "down" to "down")
        }
        if (type == "masque") {
            outbound.copyTo(proxy,
                "private_key" to "private_key", "public_key" to "public_key",
                "ip" to "ip", "ipv6" to "ipv6", "profile" to "profile",
                "vhttp" to "vhttp", "uri" to "uri", "mtu" to "mtu",
                "idle_timeout" to "idle_timeout", "keep_alive_period" to "keep_alive_period",
                "network_list" to "network_list"
            )
        }
        if (outbound.has("plugin")) {
            proxy["plugin"] = outbound.text("plugin") +
                outbound.text("plugin_opts")?.let { ";" + it }.orEmpty()
        }
        outbound.obj("tls")?.let { tls ->
            if (tls.has("enabled") && tls.boolean("enabled") == null || tls.has("insecure") && tls.boolean("insecure") == null) return emptyList()
            proxy["tls"] = tls.boolean("enabled") ?: false
            tls.copyTo(proxy, "server_name" to "sni", "insecure" to "skip-cert-verify",
                "alpn" to "alpn", "min_version" to "min_version", "max_version" to "max_version",
                "certificate_public_key_sha256" to "certificate_public_key_sha256",
                "fragment" to "fragment", "fragment_fallback_delay" to "fragment_fallback_delay",
                "record_fragment" to "record_fragment")
            tls.get("certificate")?.let { proxy["certificate"] = it.textLines() }
            tls.obj("utls")?.takeIf { it.boolean("enabled") == true }?.let {
                proxy["client-fingerprint"] = it.text("fingerprint")
            }
            tls.obj("reality")?.takeIf { it.boolean("enabled") == true }?.let {
                proxy["reality-opts"] = mapOf(
                    "public-key" to it.text("public_key"), "short-id" to it.text("short_id"),
                    "key_share" to it.text("key_share")
                )
            }
            tls.obj("ech")?.let {
                proxy["ech-opts"] = mapOf("enabled" to it.boolean("enabled"), "query-server-name" to it.text("query_server_name"), "config" to it.get("config")?.textLines())
            }
        }
        outbound.obj("transport")?.let { transport ->
            val network = transport.text("type") ?: "tcp"
            proxy["network"] = network
            val opts = mutableMapOf<String, Any?>()
            transport.copyTo(opts, "path" to "path", "host" to "host", "headers" to "headers",
                "service_name" to "grpc-service-name", "max_early_data" to "max-early-data",
                "early_data_header_name" to "early-data-header-name")
            if (network == "xhttp") transport.toMap().forEach { (key, value) -> opts[key] = value }
            proxy[transportOptions(network)] = opts
        }
        outbound.obj("obfs")?.let {
            proxy["obfs"] = it.text("type")
            proxy["obfs-password"] = it.text("password")
        }
        outbound.get("server_ports")?.let { ports ->
            if (proxy["port"] == null) proxy["port"] = ports.textList().firstOrNull()?.substringBefore(':')
            proxy["ports"] = ports.textList().joinToString(",") { it.replace(':', '-') }
        }
        if (type == "wireguard") {
            outbound.copyTo(proxy, "private_key" to "private-key", "local_address" to "address",
                "address" to "address")
            outbound.copyTo(proxy,
                "jc" to "jc", "jmin" to "jmin", "jmax" to "jmax",
                "s1" to "s1", "s2" to "s2", "s3" to "s3", "s4" to "s4",
                "h1" to "h1", "h2" to "h2", "h3" to "h3", "h4" to "h4",
                "i1" to "i1", "i2" to "i2", "i3" to "i3", "i4" to "i4", "i5" to "i5",
                "id" to "id", "ip" to "ip", "ib" to "ib",
                "header_protection_key" to "header_protection_key",
                "content_padding_addition" to "content_padding_addition",
                "rekey_after_time" to "rekey_after_time", "rekey_timeout" to "rekey_timeout",
                "reject_after_time" to "reject_after_time", "keepalive_timeout" to "keepalive_timeout",
                "max_handshake_attempts" to "max_handshake_attempts",
                "random_trailers" to "random_trailers", "disable_cookies" to "disable_cookies"
            )
            return outbound.objects("peers").mapNotNull { peer ->
                val copy = proxy.toMutableMap()
                peer.copyTo(copy, "address" to "server", "port" to "port", "public_key" to "public-key",
                    "pre_shared_key" to "pre-shared-key", "reserved" to "reserved")
                convert(copy, outbound, SourceFormat.SING_BOX)
            }.ifEmpty {
                outbound.copyTo(proxy, "peer_public_key" to "public-key", "pre_shared_key" to "pre-shared-key",
                    "reserved" to "reserved")
                listOfNotNull(convert(proxy, outbound, SourceFormat.SING_BOX))
            }
        }
        return listOfNotNull(convert(proxy, outbound, SourceFormat.SING_BOX))
    }

    private fun xray(outbound: JsonObject): List<ProtocolInput> {
        val protocol = outbound.text("protocol")?.lowercase() ?: return emptyList()
        val settings = outbound.obj("settings") ?: return emptyList()
        val type = when (protocol) {
            "shadowsocks" -> "ss"
            "hysteria" -> if (settings.text("version") == "2") "hysteria2" else return emptyList()
            else -> protocol
        }
        val base = mutableMapOf<String, Any?>("type" to type, "name" to name(outbound, type))
        xrayStream(outbound.obj("streamSettings"), base)
        if (type == "wireguard") {
            settings.copyTo(base, "secretKey" to "private-key", "address" to "address", "mtu" to "mtu",
                "reserved" to "reserved")
            return settings.objects("peers").mapNotNull { peer ->
                val endpoint = ("http://" + peer.text("endpoint")).toHttpUrlOrNull() ?: return@mapNotNull null
                val proxy = base.toMutableMap().apply {
                    put("server", endpoint.host)
                    put("port", endpoint.port)
                }
                peer.copyTo(proxy, "publicKey" to "public-key", "preSharedKey" to "pre-shared-key")
                StructuredInput.addParameters(
                    convert(proxy, outbound, SourceFormat.XRAY) ?: return@mapNotNull null,
                    buildMap {
                        peer.text("keepAlive")?.let { put("keepalive", it) }
                        peer.get("allowedIPs")?.let { put("allowed_ips", it.textList().joinToString(",")) }
                    }
                )
            }
        }
        if (type == "masque") {
            val stream = outbound.obj("streamSettings") ?: return emptyList()
            val masque = stream.obj("masqueSettings") ?: return emptyList()
            val warp = masque.obj("warp") ?: return emptyList()
            settings.copyTo(base, "address" to "server", "port" to "port")
            warp.copyTo(base, "privateKey" to "private_key", "publicKey" to "public_key")
            base["ip"] = warp.get("address")?.textList()?.joinToString(",")
            val input = convert(base, outbound, SourceFormat.XRAY) ?: return emptyList()
            return listOf(StructuredInput.addParameters(input, buildMap {
                masque.text("host")?.let { put("host", it) }
                masque.text("path")?.let { put("path", it) }
                settings.get("remoteDNS")?.let { put("remoteDNS", it.textList().joinToString(",")) }
            }))
        }
        if (type == "hysteria2") {
            settings.copyTo(base, "address" to "server", "port" to "port")
            val stream = outbound.obj("streamSettings")
            base["password"] = stream?.obj("hysteriaSettings")?.text("auth")
            stream?.obj("finalmask")?.obj("quicParams")?.copyTo(base, "brutalUp" to "up", "brutalDown" to "down")
            stream?.obj("finalmask")?.obj("quicParams")?.obj("udpHop")?.let {
                base["ports"] = it.text("ports")
                base["hop-interval"] = it.text("interval")
            }
            stream?.obj("finalmask")?.objects("udp")?.firstOrNull {
                it.text("type") == "salamander"
            }?.let {
                base["obfs"] = "salamander"
                base["obfs-password"] = it.obj("settings")?.text("password")
            }
            return listOfNotNull(convert(base, outbound, SourceFormat.XRAY))
        }
        val listKey = if (type == "vmess" || type == "vless") "vnext" else "servers"
        val servers = settings.objects(listKey).ifEmpty {
            if (settings.has("address")) listOf(settings) else emptyList()
        }
        return servers.flatMap { server ->
            val users = server.objects("users").ifEmpty { listOf(server) }
            users.mapNotNull { user ->
                val proxy = base.toMutableMap()
                server.copyTo(proxy, "address" to "server", "port" to "port",
                    "password" to "password", "method" to "cipher")
                user.copyTo(proxy, "id" to "uuid", "alterId" to "alterId", "security" to "cipher",
                    "flow" to "flow", "user" to "username", "pass" to "password")
                var result = convert(proxy, outbound, SourceFormat.XRAY)
                if (result != null && type == "vless") {
                    result = StructuredInput.addParameters(result, mapOf("encryption" to (user.text("encryption") ?: "none")))
                }
                result
            }
        }
    }

    private fun xrayStream(stream: JsonObject?, proxy: MutableMap<String, Any?>) {
        if (stream == null) return
        val rawNetwork = stream.text("network") ?: "tcp"
        val network = when (rawNetwork) {
            "raw" -> "tcp"
            "h2" -> "http"
            "http-upgrade" -> "httpupgrade"
            "splithttp" -> "xhttp"
            else -> rawNetwork
        }
        proxy["network"] = network
        val transport = stream.obj(rawNetwork + "Settings") ?: stream.obj(network + "Settings")
        val opts = mutableMapOf<String, Any?>()
        transport?.copyTo(opts, "path" to "path", "host" to "host", "headers" to "headers",
            "serviceName" to "grpc-service-name", "maxEarlyData" to "max-early-data",
            "earlyDataHeaderName" to "early-data-header-name")
        if (network == "ws" && transport?.has("host") == true) opts["headers"] = mapOf("Host" to transport.text("host"))
        proxy[transportOptions(network)] = opts
        val security = stream.text("security")?.lowercase()
        proxy["tls"] = security == "tls" || security == "reality"
        val tls = stream.obj(if (security == "reality") "realitySettings" else "tlsSettings") ?: return
        tls.copyTo(proxy, "serverName" to "sni", "allowInsecure" to "skip-cert-verify",
            "alpn" to "alpn", "fingerprint" to "client-fingerprint",
            "pinnedPeerCertSha256" to "fingerprint", "minVersion" to "min_version", "maxVersion" to "max_version")
        if (security == "reality") {
            proxy["reality-opts"] = mapOf(
                "public-key" to (tls.text("password") ?: tls.text("publicKey")),
                "short-id" to tls.text("shortId")
            )
        }
        tls.text("echConfigList")?.let {
            proxy["ech-opts"] = mapOf("enabled" to true, "config" to it)
        }
    }

    private fun transportOptions(network: String): String = when (network) {
        "grpc" -> "grpc-opts"
        "http" -> "h2-opts"
        "httpupgrade" -> "http-upgrade-opts"
        else -> network + "-opts"
    }

    private fun convert(proxy: Map<String, Any?>, native: JsonObject, format: SourceFormat): ProtocolInput? {
        val input = StructuredInput.read(proxy) ?: return null
        var result = input.copy(original = native.toString(), format = format)
        val sing = format == SourceFormat.SING_BOX
        native.obj(if (sing) "multiplex" else "mux")?.takeIf { it.boolean("enabled") == true }?.let {
            val options = it.deepCopy().apply { remove("enabled") }
            val key = if (sing) "singBoxMux" else "xrayMux"
            result = StructuredInput.addParameters(result, mapOf(key to options.toString()))
        }
        if (sing) {
            val extras = mutableMapOf<String, String>()
            listOf("max_idle_session", "hop_interval", "network", "heartbeat",
                "zero_rtt_handshake", "udp_over_stream", "udp_over_tcp",
                "insecure_concurrency", "quic_congestion_control", "quic", "workers",
                "global_padding", "authenticated_length", "packet_encoding", "path").forEach {
                native.text(it)?.let { value -> extras[it] = value }
            }
            native.objects("peers").singleOrNull()?.let { peer ->
                peer.get("allowed_ips")?.let { extras["allowed_ips"] = it.textList().joinToString(",") }
                peer.text("persistent_keepalive_interval")?.let { extras["keepalive"] = it }
            }
            native.obj("headers")?.get("Host")?.textList()?.firstOrNull()?.let { extras["host"] = it }
            native.obj("transport")?.let { transport ->
                listOf("method" to "method", "idle_timeout" to "idleTimeout", "ping_timeout" to "pingTimeout")
                    .forEach { (source, key) -> transport.text(source)?.let { extras[key] = it } }
            }
            result = StructuredInput.addParameters(result, extras)
        } else {
            val stream = native.obj("streamSettings")
            stream?.obj("hysteriaSettings")?.text("udpIdleTimeout")?.let {
                result = StructuredInput.addParameters(result, mapOf("udpIdleTimeout" to it))
            }
            val xhttp = stream?.obj("xhttpSettings") ?: stream?.obj("splithttpSettings")
            val extras = mutableMapOf<String, String>()
            xhttp?.text("mode")?.let { extras["mode"] = it }
            xhttp?.let { options ->
                val additional = options.deepCopy().apply {
                    listOf("mode", "path", "host", "extra").forEach { remove(it) }
                }
                val extra = options.get("extra")
                if (extra != null && additional.size() > 0) return null
                if (extra != null) extras["extra"] = extra.toString()
                else if (additional.size() > 0) extras["extra"] = additional.toString()
            }
            stream?.obj("grpcSettings")?.let {
                it.text("idle_timeout")?.let { value -> extras["idleTimeout"] = value + "s" }
                it.text("health_check_timeout")?.let { value -> extras["pingTimeout"] = value + "s" }
                it.text("permit_without_stream")?.let { value -> extras["permitWithoutStream"] = value }
                it.text("authority")?.let { value -> extras["authority"] = value }
                if (it.boolean("multiMode") == true) extras["mode"] = "multi"
            }
            stream?.obj("kcpSettings")?.let {
                it.text("seed")?.let { value -> extras["seed"] = value }
                it.obj("header")?.text("type")?.let { value -> extras["headerType"] = value }
            }
            stream?.obj("quicSettings")?.let {
                it.text("security")?.let { value -> extras["quicSecurity"] = value }
                it.text("key")?.let { value -> extras["key"] = value }
                it.obj("header")?.text("type")?.let { value -> extras["headerType"] = value }
            }
            (stream?.obj("tcpSettings") ?: stream?.obj("rawSettings"))?.obj("header")
                ?.takeIf { it.text("type") == "http" }?.let {
                    extras["headerType"] = "http"
                    it.obj("request")?.let { request ->
                        request.get("path")?.textList()?.firstOrNull()?.let { value -> extras["path"] = value }
                        request.obj("headers")?.get("Host")?.textList()?.let { values ->
                            extras["host"] = values.joinToString(",")
                        }
                    }
                }
            native.obj("settings")?.obj("headers")?.get("Host")?.textList()?.firstOrNull()
                ?.let { extras["host"] = it }
            (stream?.obj("tlsSettings") ?: stream?.obj("realitySettings"))?.let {
                it.text("verifyPeerCertByName")?.let { value -> extras["verifyPeerCertByName"] = value }
                it.text("spiderX")?.let { value -> extras["spx"] = value }
            }
            result = StructuredInput.addParameters(result, extras)
        }
        return result
    }

    private fun name(json: JsonObject, fallback: String): String =
        json.text("remarks") ?: json.text("name") ?: json.text("tag") ?: fallback

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
            it.takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.orEmpty()

    private fun JsonObject.text(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf(String::isNotBlank)

    private fun JsonObject.boolean(key: String): Boolean? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let {
            when (it.asString.lowercase()) { "true", "1" -> true; "false", "0" -> false; else -> null }
        }

    private fun JsonObject.copyTo(target: MutableMap<String, Any?>, vararg keys: Pair<String, String>) {
        keys.forEach { (source, destination) ->
            get(source)?.takeUnless { it.isJsonNull }?.let { target[destination] = it.toValue() }
        }
    }

    private fun JsonElement.toValue(): Any? = when {
        isJsonNull -> null
        isJsonArray -> asJsonArray.map { it.toValue() }
        isJsonObject -> asJsonObject.toMap()
        asJsonPrimitive.isBoolean -> asBoolean
        asJsonPrimitive.isNumber -> asNumber
        else -> asString
    }

    private fun JsonObject.toMap(): Map<String, Any?> = entrySet().associate { it.key to it.value.toValue() }
    private fun JsonElement.textList(): List<String> =
        if (isJsonArray) asJsonArray.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString }
        else listOfNotNull(takeIf(JsonElement::isJsonPrimitive)?.asString)
    private fun JsonElement.textLines(): String = textList().joinToString("\n")
}
