package io.github.all2next.vpn.core.engine.singbox

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.engine.CORE_TUN_INBOUND_TAG
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.RoutingModes
import io.github.all2next.vpn.shared.model.RoutingRule
import io.github.all2next.vpn.shared.model.RoutingSettings
import io.github.all2next.vpn.shared.model.effectiveOutboundTag
import io.github.all2next.vpn.shared.model.ExitIpTestTargets
import io.github.all2next.vpn.core.platform.vpn.TunnelSpec
import java.io.File
import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.PolicySettings
import io.github.all2next.vpn.core.engine.ClashEndpoint

/**
 * sing-box 配置生成器
 */
class SingBoxConfigGenerator {
    private companion object {
        val IPV4_ADDRESS = Regex(
            "^((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}" +
                "(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$"
        )
    }

    // 紧凑 JSON 可以减少配置解析开销；调试日志本身会截断配置，无需美化输出。
    private val gson: Gson = Gson()
    private val outboundBuilder = SingBoxOutboundBuilder()
    
    /** 生成完整的 sing-box 配置。 */
    internal fun generateConfig(
        pool: PolicyPool,
        proxyMode: ProxyMode,
        policy: PolicySettings = PolicySettings(),
        control: ClashEndpoint? = null,
        dnsSettings: DnsSettings = DnsSettings(),
        internalSocksEndpoint: LocalSocksEndpoint? = null,
        lanInbound: LanInboundSettings = LanInboundSettings(),
        hysteriaUpMbps: Int = AppConfig.HYSTERIA_UP_MBPS,
        hysteriaDownMbps: Int = AppConfig.HYSTERIA_DOWN_MBPS,
        routingSettings: RoutingSettings = RoutingSettings(),
        ruleSetDirectory: File? = null,
        ruleSetUrls: Map<String, String> = emptyMap(),
        coreTun: TunnelSpec? = null
    ): String {
        val hasProxy = pool.nodes.isNotEmpty()
        if (hasProxy) pool.validate() else require(pool == PolicyPool.EMPTY && proxyMode == ProxyMode.DIRECT)
        val nodes = pool.nodes.values.toList()
        val modes = RoutingModes(proxyMode, lanInbound.proxyMode.takeIf { lanInbound.enabled })
        val scope = ModeRules(lanInbound.enabled, coreTun != null)
        val userRules = if (hasProxy) routingSettings.rules.filter { it.enabled }.mapNotNull { rule ->
            val match = conditions(rule)
            // Unsupported process-only imports must never become catch-all rules.
            if (rule.processes.isNotEmpty() && match.size() == 0) null else rule to match
        } else emptyList()

        val config = JsonObject().apply {
            // 从节点中提取唯一域名（忽略 IP 地址），以防止路由环路/DNS 死锁
            val (nodeIPs, nodeDomains) = nodes.map { it.spec.endpoint.host }.distinct().partition {
                IPV4_ADDRESS.matches(it) || it.contains(":")
            }
                
            add("log", createLogConfig())
            add(
                "dns",
                createDnsConfig(
                    nodeDomains,
                    dnsSettings,
                    scope, userRules, hasProxy
                )
            )
            add("inbounds", createInbounds(
                internalSocksEndpoint, lanInbound, coreTun
            ))
            add(
                "outbounds",
                outboundBuilder.createOutbounds(
                    pool, policy,
                    hysteriaUpMbps,
                    hysteriaDownMbps
                )
            )
            add(
                "route",
                createRoute(
                    pool.groups.keys,
                    nodeDomains,
                    nodeIPs,
                    userRules, scope, hasProxy,
                    dnsSettings.directDomainStrategy.singBoxStrategy(),
                    ruleSetDirectory,
                    ruleSetUrls
                )
            )
            add("experimental", createExperimental(control, modes))
        }
        return gson.toJson(outboundBuilder.completeConfig(config, nodes))
    }
    
    /**
     * 生成用于延迟测试的配置
     * 仍然支持单节点测试（用于Socket测试无法连接时的回退）
     */
    fun generateTestConfig(
        node: Node,
        localPort: Int = 10808,
        hysteriaUpMbps: Int = AppConfig.HYSTERIA_UP_MBPS,
        hysteriaDownMbps: Int = AppConfig.HYSTERIA_DOWN_MBPS
    ): String {
        val isDomainServer = !IPV4_ADDRESS.matches(node.spec.endpoint.host) && !node.spec.endpoint.host.contains(":")
        val config = JsonObject().apply {
            add("log", JsonObject().apply {
                addProperty("level", "error")
            })
            add("dns", JsonObject().apply {
                add("servers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("type", "udp")
                        addProperty("tag", "dns-direct")
                        addProperty("server", AppConfig.VPN_DNS_PRIMARY)
                    })
                    add(JsonObject().apply {
                        addProperty("type", "udp")
                        addProperty("tag", "dns-local")
                        addProperty("server", AppConfig.VPN_DNS_CHINA)
                    })
                })
                add("rules", JsonArray().apply {
                    if (isDomainServer) {
                        add(JsonObject().apply {
                            add("domain", JsonArray().apply { add(node.spec.endpoint.host) })
                            addProperty("server", "dns-local")
                        })
                    }
                    add(JsonObject().apply {
                        addProperty("server", "dns-direct")
                    })
                })
            })
            add("inbounds", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "socks")
                    addProperty("tag", "socks-in")
                    addProperty("listen", "127.0.0.1")
                    addProperty("listen_port", localPort)
                })
            })
            add("outbounds", JsonArray().apply {
                add(
                    outboundBuilder.createNodeOutbound(node, "proxy", hysteriaUpMbps, hysteriaDownMbps)
                ) // 单节点测试直接用proxy tag
                add(JsonObject().apply {
                    addProperty("type", "direct")
                    addProperty("tag", "direct")
                })
            })
            add("route", JsonObject().apply {
                addProperty("default_domain_resolver", "dns-local")
                add("rules", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("protocol", "dns")
                    addProperty("action", "hijack-dns")
                    })
                    if (isDomainServer) {
                        add(JsonObject().apply {
                            add("domain", JsonArray().apply { add(node.spec.endpoint.host) })
                            addProperty("outbound", "direct")
                        })
                    }
                })
                addProperty("final", "proxy")
            })
        }
        return gson.toJson(outboundBuilder.completeConfig(config, listOf(node)))
    }
    
    /**
     * 生成一个进程承载多个独立 SOCKS 入站和 Clash API 的批量测速配置。
     * URL 测试直接调用内核 Clash API 的延迟测试接口，SOCKS 入站供同一批次的带宽测速复用。
     */
    fun generateUrlTestBatchConfig(
        nodes: List<Node>,
        endpoints: List<LocalSocksEndpoint>,
        clashApiPort: Int,
        secret: String = "",
        hysteriaUpMbps: Int = AppConfig.HYSTERIA_UP_MBPS,
        hysteriaDownMbps: Int = AppConfig.HYSTERIA_DOWN_MBPS
    ): String {
        require(nodes.isNotEmpty()) { "URL Test 批次至少需要一个节点" }
        require(nodes.size == endpoints.size) { "节点与 SOCKS 入站数量不一致" }
        require(nodes.map(Node::id).toSet().size == nodes.size) { "URL Test 节点 ID 必须唯一" }
        val config = JsonObject().apply {
            add("log", JsonObject().apply { addProperty("level", "warn") })
            // DNS 必须走 direct 避免通过代理解析代理服务器域名。
            add("dns", JsonObject().apply {
                add("servers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("type", "udp")
                        addProperty("tag", "dns-direct")
                        addProperty("server", AppConfig.VPN_DNS_PRIMARY)
                    })
                    add(JsonObject().apply {
                        addProperty("type", "udp")
                        addProperty("tag", "dns-local")
                        addProperty("server", AppConfig.VPN_DNS_CHINA)
                    })
                })
            })
            add("outbounds", JsonArray().apply {
                nodes.forEach { node ->
                    add(outboundBuilder.createNodeOutbound(node, node.id, hysteriaUpMbps, hysteriaDownMbps))
                }
                add(JsonObject().apply {
                    addProperty("type", "direct")
                    addProperty("tag", "direct")
                })
            })
            add("route", JsonObject().apply {
                addProperty("final", "direct")
                addProperty("default_domain_resolver", "dns-direct")
            })
            add("experimental", JsonObject().apply {
                add("clash_api", JsonObject().apply {
                    addProperty("external_controller", "127.0.0.1:$clashApiPort")
                    if (secret.isNotEmpty()) addProperty("secret", secret)
                })
            })
        }
        return composeUrlTestBatchConfig(config, nodes, endpoints)
    }

    internal fun composeUrlTestBatchConfig(
        config: JsonObject,
        nodes: List<Node>,
        endpoints: List<LocalSocksEndpoint>
    ): String {
        require(nodes.isNotEmpty()) { "URL Test 批次至少需要一个节点" }
        require(nodes.size == endpoints.size) { "节点与 SOCKS 入站数量不一致" }
        config.add("inbounds", JsonArray().apply {
            endpoints.forEachIndexed { index, endpoint ->
                add(JsonObject().apply {
                    addProperty("type", "socks")
                    addProperty("tag", "urltest-in-$index")
                    addProperty("listen", endpoint.address)
                    addProperty("listen_port", endpoint.port)
                })
            }
        })
        val rules = JsonArray()
        nodes.forEachIndexed { index, node ->
            rules.add(JsonObject().apply {
                add("inbound", JsonArray().apply { add("urltest-in-$index") })
                addProperty("action", "route")
                addProperty("outbound", node.id)
            })
        }
        config.getAsJsonObject("route").add("rules", rules)
        return gson.toJson(outboundBuilder.completeConfig(config, nodes))
    }
    
    private fun createLogConfig(): JsonObject {
        return JsonObject().apply {
            addProperty("level", "info")
            addProperty("timestamp", true)
        }
    }
    
    private fun createDnsConfig(
        nodeDomains: List<String>,
        dnsSettings: DnsSettings,
        scope: ModeRules,
        userRules: List<Pair<RoutingRule, JsonObject>>,
        hasProxy: Boolean
    ): JsonObject {
        val serverAddressStrategy = dnsSettings.serverDomainStrategy.singBoxStrategy()
        val servers = JsonArray().apply {
            // 使用系统 DNS 解析自定义 DNS 服务器的域名，避免解析链路自引用。
            add(JsonObject().apply {
                addProperty("type", "local")
                addProperty("tag", "dns-local")
            })
            addDnsServer(dnsSettings.directDns, "dns-direct", null, "dns-local", serverAddressStrategy)
            if (hasProxy) {
                addDnsServer(dnsSettings.remoteDns, "dns-remote", "proxy", "dns-direct", serverAddressStrategy)
            }
        }

        val rules = JsonArray()

        // 1. 通过直连 DNS 解析代理服务器域名，避免代理出口和 DNS 之间互相等待。
        if (nodeDomains.isNotEmpty()) {
            rules.add(JsonObject().apply {
                add("domain", JsonArray().apply { nodeDomains.forEach { add(it) } })
                addProperty("server", "dns-direct")
            })
        }

        rules.add(scope.match(ProxyMode.DIRECT).apply { addProperty("server", "dns-direct") })
        val fake = hasProxy && dnsSettings.fakeDnsEnabled
        if (fake) {
            servers.add(JsonObject().apply {
                addProperty("type", "fakeip")
                addProperty("tag", "dns-fake")
                addProperty("inet4_range", "198.18.0.0/15")
                addProperty("inet6_range", "fc00::/18")
            })
        }
        fun remote(mode: ProxyMode, condition: JsonObject = JsonObject()) {
            if (fake) {
                val address = condition.deepCopy().apply {
                    add("query_type", JsonArray().apply { add("A"); add("AAAA") })
                }
                rules.add(scope.match(mode, address).apply {
                    addProperty("server", "dns-fake")
                    addProperty("disable_cache", true)
                })
            }
            rules.add(scope.match(mode, condition).apply { addProperty("server", "dns-remote") })
        }
        if (hasProxy) {
            remote(ProxyMode.GLOBAL)
            // Only domain-only conditions can be evaluated before dialing. Preserve rule order.
            if (dnsSettings.dnsRoutingEnabled) {
                for ((rule, match) in userRules) {
                    if (rule.domains.isEmpty() || rule.ips.isNotEmpty() ||
                        rule.ports.isNotBlank() || rule.network.isNotBlank() || rule.protocols.isNotEmpty() ||
                        match.size() == 0) continue
                    when (rule.effectiveOutboundTag) {
                        "direct" -> rules.add(scope.match(ProxyMode.RULE, match).apply { addProperty("server", "dns-direct") })
                        "block" -> rules.add(scope.match(ProxyMode.RULE, match).apply { addProperty("action", "reject") })
                        else -> remote(ProxyMode.RULE, match)
                    }
                }
            }
            remote(ProxyMode.RULE)
        } else {
            for (mode in listOf(ProxyMode.RULE, ProxyMode.GLOBAL)) {
                rules.add(scope.match(mode).apply { addProperty("action", "reject") })
            }
        }
        return JsonObject().apply {
            add("servers", servers)
            add("rules", rules)
            addProperty("final", "dns-direct")
            dnsSettings.remoteDomainStrategy.singBoxStrategy()?.let { addProperty("strategy", it) }
        }
    }

    private class ModeRules(withLan: Boolean, withTun: Boolean) {
        private val phone = buildList {
            add("internal-socks-in")
            if (withTun) add(CORE_TUN_INBOUND_TAG)
        }
        private val guards = ProxyMode.entries.associateWith { mode ->
            val matches = RoutingModes.combinations(withLan).filter { it.phone == mode || it.lan == mode }
            val choices = matches.map { pair ->
                JsonObject().apply {
                    addProperty("clash_mode", pair.name)
                    add("inbound", JsonArray().apply {
                        if (pair.phone == mode) phone.forEach(::add)
                        if (pair.lan == mode) add("lan-socks-in")
                    })
                }
            }
            choices.singleOrNull() ?: logical("or", choices)
        }

        // A single-inbound session uses ordinary clash_mode rules. With LAN, AND the
        // original condition with the inbound/mode pairs, keeping one copy of each rule.
        fun match(mode: ProxyMode, condition: JsonObject = JsonObject()): JsonObject {
            val guard = guards.getValue(mode)
            if (condition.size() == 0) return guard.deepCopy()
            if (guard.has("clash_mode")) return condition.deepCopy().apply {
                guard.entrySet().forEach { (key, value) -> add(key, value) }
            }
            return logical("and", listOf(guard, condition))
        }

        private fun logical(operator: String, items: List<JsonObject>) = JsonObject().apply {
            addProperty("type", "logical")
            addProperty("mode", operator)
            add("rules", JsonArray().apply { items.forEach(::add) })
        }
    }

    private fun JsonArray.addDnsServer(
        address: String,
        tag: String,
        detour: String?,
        domainResolver: String,
        serverAddressStrategy: String?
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
        val server = uri.host?.removeSurrounding("[", "]") ?: address.substringBefore(':')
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
                serverAddressStrategy?.let { addProperty("strategy", it) }
            })
            if (type == "https") {
                addProperty("path", uri.path?.takeIf(String::isNotBlank) ?: "/dns-query")
            }
            // 当前端点策略用于 DNS 结果，服务器地址策略用于解析上面的 server 字段。
        })
    }

    private fun DnsDomainStrategy.singBoxStrategy(): String? =
        takeUnless { it == DnsDomainStrategy.AUTO }?.configValue
    
    private fun createInbounds(
        endpoint: LocalSocksEndpoint?,
        lanInbound: LanInboundSettings,
        coreTun: TunnelSpec? = null
    ): JsonArray {
        return JsonArray().apply {
            // 这个环回入口供应用内探测使用，HEV 模式也通过它转发流量。
            endpoint?.let { socks ->
                add(JsonObject().apply {
                    addProperty("type", "socks")
                    addProperty("tag", "internal-socks-in")
                    addProperty("listen", socks.address)
                    addProperty("listen_port", socks.port)
                    socks.credentials?.let { credentials ->
                        add("users", JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("username", credentials.username)
                                addProperty("password", credentials.password)
                            })
                        })
                    }
                })
            }

            coreTun?.let { tunnel ->
                add(JsonObject().apply {
                    addProperty("type", "tun")
                    addProperty("tag", CORE_TUN_INBOUND_TAG)
                    addProperty("mtu", tunnel.mtu)
                    // 省略已弃用的 stack 字段，使用 sing-tun 原生协议栈。
                    addProperty("auto_route", false)
                    add("address", JsonArray().apply { tunnel.addresses.forEach { add(it.cidr) } })
                })
            }

            // 局域网入站不经过 HEV TUN，直接复用当前核心的出站和分流规则。
            if (lanInbound.enabled) {
                add(JsonObject().apply {
                    addProperty("type", "socks")
                    addProperty("tag", "lan-socks-in")
                    addProperty("listen", "0.0.0.0")
                    addProperty("listen_port", lanInbound.port)
                    if (lanInbound.username.isNotBlank() && lanInbound.password.isNotBlank()) {
                        add("users", JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("username", lanInbound.username)
                                addProperty("password", lanInbound.password)
                            })
                        })
                    }
                })
            }
        }
    }

    private fun createRoute(
        groupTags: Set<String>,
        nodeDomains: List<String>,
        nodeIPs: List<String>,
        userRules: List<Pair<RoutingRule, JsonObject>>,
        scope: ModeRules,
        hasProxy: Boolean,
        directStrategy: String?,
        ruleSetDirectory: File?,
        ruleSetUrls: Map<String, String>
    ): JsonObject {
        val rules = JsonArray()

        // 1. 劫持 DNS 流量
        rules.add(JsonObject().apply {
            // HEV 会原样转发所有 DNS 记录类型，因此按端口匹配，避免依赖协议嗅探。
            addProperty("port", 53)
            addProperty("action", "hijack-dns")
        })
        // HEV 仅负责数据面，应用通常连接已解析的 IP；执行分流规则前需恢复 HTTP/TLS/QUIC 域名。
        rules.add(JsonObject().apply {
            addProperty("action", "sniff")
        })

        // 代理服务器域名 -> 直接连接（避免循环）
        if (nodeDomains.isNotEmpty()) {
            rules.add(JsonObject().apply {
                add("domain", JsonArray().apply { nodeDomains.forEach { add(it) } })
                addProperty("outbound", "direct")
            })
        }
        
        // 代理服务器 IP -> 直接连接 (在所有模式下都需要，避免路由死循环)
        if (nodeIPs.isNotEmpty()) {
            rules.add(JsonObject().apply {
                add("ip_cidr", JsonArray().apply {
                    nodeIPs.forEach {
                        if (it.contains(":")) {
                            // 移除可能存在的方括号 (sing-box ip_cidr 不支持方括号)
                            val cleanIp = it.replace("[", "").replace("]", "")
                            add("$cleanIp/128") // IPv6
                        } else {
                            add("$it/32") // IPv4
                        }
                    }
                })
                addProperty("outbound", "direct")
            })
        }

        // System handling ends here. Without nodes, never fall back to direct for proxy traffic.
        rules.add(scope.match(ProxyMode.DIRECT).apply { addProperty("outbound", "direct") })
        rules.add(scope.match(ProxyMode.GLOBAL).apply {
            if (hasProxy) addProperty("outbound", "proxy") else addProperty("action", "reject")
        })
        if (hasProxy) {
            rules.add(scope.match(ProxyMode.RULE, JsonObject().apply {
                add("domain", JsonArray().apply { ExitIpTestTargets.hosts.forEach(::add) })
            }).apply { addProperty("outbound", "proxy") })
        } else {
            rules.add(scope.match(ProxyMode.RULE).apply { addProperty("action", "reject") })
        }
        val requiredRuleSetTags = linkedSetOf<String>()
        for ((rule, match) in userRules) {
            match.getAsJsonArray("rule_set")?.forEach { requiredRuleSetTags.add(it.asString) }
            val outbound = rule.effectiveOutboundTag
            rules.add(scope.match(ProxyMode.RULE, match).apply {
                if (outbound == "block" || (outbound.startsWith("policy-") && outbound !in groupTags)) {
                    addProperty("action", "reject")
                } else {
                    addProperty("outbound", outbound)
                }
            })
        }
        return JsonObject().apply {
            add("rules", rules)
            if (requiredRuleSetTags.isNotEmpty()) {
                add("rule_set", JsonArray().apply {
                    requiredRuleSetTags.forEach { tag ->
                        add(JsonObject().apply {
                            addProperty("tag", tag)
                            addProperty("format", "binary")
                            val localFile = ruleSetDirectory?.let { File(it, "$tag.srs") }
                                ?.takeIf(File::isFile)
                            if (localFile != null) {
                                addProperty("type", "local")
                                addProperty("path", localFile.absolutePath)
                            } else {
                                addProperty("type", "remote")
                                val family = if (tag.startsWith("geosite-")) "sing-geosite" else "sing-geoip"
                                addProperty(
                                    "url",
                                    ruleSetUrls[tag] ?:
                                        "https://testingcf.jsdelivr.net/gh/SagerNet/$family@rule-set/$tag.srs"
                                )
                                // sing-box 1.15 rejects download_detour at startup. An inline
                                // HTTP client dials directly without routing through the proxy.
                                add("http_client", JsonObject().apply {
                                    addProperty("domain_resolver", "dns-direct")
                                })
                            }
                        })
                    }
                })
            }
            
            // Android assigns the routes and excludes the shared app and core UID.
            addProperty("final", if (hasProxy) "proxy" else "direct")
            add("default_domain_resolver", JsonObject().apply {
                addProperty("server", "dns-direct")
                directStrategy?.let { addProperty("strategy", it) }
            })
        }
    }

    private fun normalizeIpCidr(value: String): String {
        val normalized = value.trim().removePrefix("[").removeSuffix("]")
        if (normalized.contains("/")) return normalized
        return if (normalized.contains(":")) "$normalized/128" else "$normalized/32"
    }

    private fun conditions(rule: RoutingRule): JsonObject {
        val domains = rule.domains
        val ips = rule.ips
        val exactDomains = mutableListOf<String>()
        val suffixDomains = mutableListOf<String>()
        val keywordDomains = mutableListOf<String>()
        val regexpDomains = mutableListOf<String>()
        val ipCidrs = mutableListOf<String>()
        var privateIp = false
        val ruleSetTags = mutableListOf<String>()

        domains.forEach { raw ->
            val value = raw.trim()
            when {
                value.startsWith("geosite:", ignoreCase = true) ->
                    value.substringAfter(':').toRuleSetTag("geosite-")
                        ?.let(ruleSetTags::add)
                value.startsWith("full:", ignoreCase = true) ->
                    exactDomains += value.substringAfter(':')
                value.startsWith("domain:", ignoreCase = true) ->
                    suffixDomains += value.substringAfter(':')
                value.startsWith("keyword:", ignoreCase = true) ->
                    keywordDomains += value.substringAfter(':')
                value.startsWith("regexp:", ignoreCase = true) ->
                    regexpDomains += value.substringAfter(':')
                else -> suffixDomains += value
            }
        }
        ips.forEach { raw ->
            val value = raw.trim()
            if (value.startsWith("geoip:", ignoreCase = true)) {
                val tag = value.substringAfter(':').lowercase()
                if (tag == "private") privateIp = true
                else tag.toRuleSetTag("geoip-")?.let(ruleSetTags::add)
            } else {
                ipCidrs += normalizeIpCidr(value)
            }
        }

        val (singlePorts, portRanges) = parseRoutingPorts(rule.ports)
        val networks = rule.network.split(',').map(String::trim)
            .filter(String::isNotBlank).distinct()
        return JsonObject().apply {
            if (exactDomains.isNotEmpty()) add("domain", JsonArray().apply {
                exactDomains.forEach(::add)
            })
            if (suffixDomains.isNotEmpty()) add("domain_suffix", JsonArray().apply {
                suffixDomains.forEach(::add)
            })
            if (keywordDomains.isNotEmpty()) add("domain_keyword", JsonArray().apply {
                keywordDomains.forEach(::add)
            })
            if (regexpDomains.isNotEmpty()) add("domain_regex", JsonArray().apply {
                regexpDomains.forEach(::add)
            })
            if (ipCidrs.isNotEmpty()) add("ip_cidr", JsonArray().apply {
                ipCidrs.forEach(::add)
            })
            if (privateIp) addProperty("ip_is_private", true)
            if (ruleSetTags.isNotEmpty()) add("rule_set", JsonArray().apply {
                ruleSetTags.forEach(::add)
            })
            if (singlePorts.isNotEmpty()) add("port", JsonArray().apply {
                singlePorts.forEach(::add)
            })
            if (portRanges.isNotEmpty()) add("port_range", JsonArray().apply {
                portRanges.forEach(::add)
            })
            if (networks.isNotEmpty()) add("network", JsonArray().apply {
                networks.forEach(::add)
            })
            if (rule.protocols.isNotEmpty()) add("protocol", JsonArray().apply {
                rule.protocols.forEach(::add)
            })
        }
    }

    private fun String.toRuleSetTag(prefix: String): String? {
        val name = trim().lowercase()
        if (name.isEmpty() || !name.matches(Regex("[a-z0-9_-]+"))) return null
        return "$prefix$name"
    }

    private fun parseRoutingPorts(value: String): Pair<List<Int>, List<String>> {
        val ports = mutableListOf<Int>()
        val ranges = mutableListOf<String>()
        value.split(',', '\n').map(String::trim).filter(String::isNotBlank).forEach { part ->
            val separator = when {
                '-' in part -> '-'
                ':' in part -> ':'
                else -> null
            }
            if (separator == null) {
                part.toIntOrNull()?.takeIf { it in 0..65_535 }?.let(ports::add)
            } else {
                val bounds = part.split(separator, limit = 2)
                val start = bounds.getOrNull(0)?.toIntOrNull()
                val end = bounds.getOrNull(1)?.toIntOrNull()
                if (start != null && end != null && start in 0..65_535 && end in start..65_535) {
                    ranges += "$start:$end"
                }
            }
        }
        return ports.distinct() to ranges.distinct()
    }
    
    private fun createExperimental(control: ClashEndpoint?, modes: RoutingModes) = JsonObject().apply {
        add("clash_api", JsonObject().apply {
            addProperty("default_mode", modes.name)
            if (control != null) {
                addProperty("external_controller", "127.0.0.1:${control.port}")
                addProperty("secret", control.secret)
            }
        })
        add("cache_file", JsonObject().apply { addProperty("enabled", true) })
    }
}
