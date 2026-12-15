package io.github.all2next.vpn.core.engine.xray

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.engine.CORE_TUN_INBOUND_TAG
import io.github.all2next.vpn.core.engine.CoreRequest
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.IpFamilyRoutingSettings
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.ExitIpTestTargets
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.shared.model.decodeRoutingRuleValues
import io.github.all2next.vpn.shared.model.effectiveOutboundTag
import io.github.all2next.vpn.shared.model.normalizeRoutingRuleValue

internal object XrayVpnConfig {
    fun generate(request: CoreRequest): String {
        val base = JsonParser.parseString(XrayConfigGenerator().generateCoreConfig(
            request.node,
            request.endpoint,
            request.hysteriaUpMbps,
            request.hysteriaDownMbps,
            request.settings?.lanInbound ?: LanInboundSettings(),
            request.coreTun(ProxyCore.XRAY)
        )).asJsonObject
        return compose(base, request)
    }

    /** 将多个单节点配置合并为一个 Xray 进程，每个 SOCKS 入站只允许命中对应节点。 */
    fun generateUrlTestBatch(requests: List<CoreRequest>): String {
        require(requests.isNotEmpty()) { "URL Test 批次至少需要一个节点" }
        require(requests.none(CoreRequest::isVpn)) { "批量测速配置不能包含 VPN 请求" }
        val bases = requests.map { request ->
            JsonParser.parseString(
                XrayConfigGenerator().generateCoreConfig(
                    request.node,
                    request.endpoint,
                    request.hysteriaUpMbps,
                    request.hysteriaDownMbps
                )
            ).asJsonObject
        }
        return composeUrlTestBatch(bases)
    }

    internal fun composeUrlTestBatch(bases: List<JsonObject>): String {
        require(bases.isNotEmpty()) { "URL Test 批次至少需要一个基础配置" }
        val inbounds = JsonArray()
        val outbounds = JsonArray()
        val rules = JsonArray()
        bases.forEachIndexed { index, base ->
            val inbound = base.getAsJsonArray("inbounds")?.firstOrNull()?.asJsonObject?.deepCopy()
                ?: error("Xray 基础配置缺少入站")
            val outbound = base.getAsJsonArray("outbounds")?.firstOrNull()?.asJsonObject?.deepCopy()
                ?: error("Xray 基础配置缺少节点出站")
            val inboundTag = "urltest-in-$index"
            val outboundTag = "urltest-out-$index"
            inbounds.add(inbound.apply { addProperty("tag", inboundTag) })
            outbounds.add(outbound.apply { addProperty("tag", outboundTag) })
            rules.add(rule(outboundTag).apply { add("inboundTag", strings(inboundTag)) })
        }
        return JsonObject().apply {
            bases.first().getAsJsonObject("log")?.let { add("log", it.deepCopy()) }
            add("inbounds", inbounds)
            add("outbounds", outbounds)
            add("routing", JsonObject().apply {
                addProperty("domainStrategy", "AsIs")
                add("rules", rules)
            })
        }.toString()
    }

    internal fun compose(base: JsonObject, request: CoreRequest): String {
        val inbound = base.getAsJsonArray("inbounds")[0].asJsonObject
        inbound.addProperty("tag", "internal-socks-in")
        val outboundNodes = request.outboundNodes.ifEmpty { listOf(request.node) }
        val failoverEnabled = request.isVpn && outboundNodes.size > 1 &&
            request.failoverProbeEndpoints.size == outboundNodes.size
        val primaryOutboundTag = if (failoverEnabled) failoverOutboundTag(0) else "proxy"
        base.getAsJsonArray("outbounds")[0].asJsonObject.addProperty("tag", primaryOutboundTag)
        if (failoverEnabled) {
            val generator = XrayConfigGenerator()
            outboundNodes.forEachIndexed { index, node ->
                val probeEndpoint = request.failoverProbeEndpoints[node.id]
                    ?: error("Xray 故障预检缺少节点入站")
                base.getAsJsonArray("inbounds").add(JsonObject().apply {
                    addProperty("listen", probeEndpoint.address)
                    addProperty("port", probeEndpoint.port)
                    addProperty("protocol", "socks")
                    addProperty("tag", failoverProbeInboundTag(index))
                    add("settings", JsonObject().apply {
                        addProperty("auth", "noauth")
                        addProperty("udp", true)
                        addProperty("ip", "127.0.0.1")
                    })
                })
            }
            outboundNodes.drop(1).forEachIndexed { index, node ->
                val candidateBase = JsonParser.parseString(
                    generator.generateCoreConfig(
                        node,
                        request.endpoint,
                        request.hysteriaUpMbps,
                        request.hysteriaDownMbps,
                        request.settings!!.lanInbound
                    )
                ).asJsonObject
                val candidateOutbound = candidateBase.getAsJsonArray("outbounds")
                    .firstOrNull()?.asJsonObject?.deepCopy()
                    ?: error("Xray 备用节点配置缺少出站")
                candidateOutbound.addProperty("tag", failoverOutboundTag(index + 1))
                base.getAsJsonArray("outbounds").add(candidateOutbound)
            }
        }
        val rules = JsonArray()
        if (failoverEnabled) {
            // 预检入站固定路由到对应节点，不触碰当前 VPN 流量使用的 balancer。
            outboundNodes.forEachIndexed { index, _ ->
                rules.add(rule(failoverOutboundTag(index)).apply {
                    add("inboundTag", strings(failoverProbeInboundTag(index)))
                    addProperty("network", "tcp,udp")
                })
            }
        }
        if (request.isVpn) {
            val settings = request.settings!!
            val ipFamilySettings = settings.ipFamilySettings.normalized()
            val dnsSettings = settings.dnsSettings
            val phoneInboundTags = buildList {
                add("internal-socks-in")
                if (request.inboundMode(ProxyCore.XRAY).usesCoreTun) add(CORE_TUN_INBOUND_TAG)
            }
            val routingInboundTags = buildList {
                addAll(phoneInboundTags)
                if (settings.lanInbound.enabled && settings.lanInbound.proxyMode == settings.proxyMode) {
                    add("lan-socks-in")
                }
            }
            val strategy = ipFamilySettings.xrayTargetStrategy()
            base.getAsJsonArray("outbounds").forEach { element ->
                val outbound = element.asJsonObject
                val tag = outbound.get("tag")?.asString
                if (outbound.get("protocol").asString == "freedom" ||
                    tag == "proxy" || tag?.startsWith(FAILOVER_OUTBOUND_PREFIX) == true
                ) {
                    val stream = outbound.getAsJsonObject("streamSettings") ?: JsonObject().also {
                        outbound.add("streamSettings", it)
                    }
                    val sockopt = stream.getAsJsonObject("sockopt") ?: JsonObject().also { stream.add("sockopt", it) }
                    sockopt.addProperty("domainStrategy", strategy)
                }
            }
            base.getAsJsonArray("outbounds").add(JsonObject().apply {
                addProperty("protocol", "dns")
                addProperty("tag", "dns-out")
                add("settings", JsonObject().apply {
                    add("rules", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("action", "hijack")
                            addProperty("qType", "1,28")
                        })
                        add(JsonObject().apply { addProperty("action", "direct") })
                    })
                    addProperty("network", "tcp")
                    addProperty("address", AppConfig.VPN_DNS_PRIMARY)
                    addProperty("port", 53)
                })
                // Forward SRV/TXT/HTTPS and other non-address queries through the
                // chosen proxy, instead of sending them back to the virtual TUN DNS IP.
                add("streamSettings", JsonObject().apply {
                    add("sockopt", JsonObject().apply { addProperty("dialerProxy", primaryOutboundTag) })
                })
            })
            if (dnsSettings.fakeDnsEnabled) {
                base.add("fakeDns", when {
                    ipFamilySettings.ipv4Enabled && ipFamilySettings.ipv6Enabled -> JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("ipPool", "198.18.0.0/15")
                            addProperty("poolSize", 32_768)
                        })
                        add(JsonObject().apply {
                            addProperty("ipPool", "fc00::/18")
                            addProperty("poolSize", 32_768)
                        })
                    }
                    ipFamilySettings.ipv4Enabled -> JsonObject().apply {
                        addProperty("ipPool", "198.18.0.0/15")
                        addProperty("poolSize", 65_535)
                    }
                    else -> JsonObject().apply {
                        addProperty("ipPool", "fc00::/18")
                        addProperty("poolSize", 65_535)
                    }
                })
                base.getAsJsonArray("inbounds").forEach { element ->
                    val sniffing = element.asJsonObject.getAsJsonObject("sniffing")
                        ?: JsonObject().also { element.asJsonObject.add("sniffing", it) }
                    val overrides = sniffing.getAsJsonArray("destOverride")
                        ?: JsonArray().also { sniffing.add("destOverride", it) }
                    if (!overrides.any { it.asString.equals("fakedns", ignoreCase = true) }) {
                        overrides.add("fakedns")
                    }
                }
            }
            rules.add(rule("dns-out").apply {
                addProperty("port", "53")
                add(
                    "inboundTag",
                    JsonArray().apply {
                        phoneInboundTags.forEach(::add)
                        if (settings.lanInbound.enabled) add("lan-socks-in")
                    }
                )
            })
            rules.add(rule("direct").apply { add("inboundTag", strings("dns-bootstrap")) })
            rules.add(rule("proxy").apply { add("inboundTag", strings("dns-remote")) })
            rules.add(rule("proxy").apply {
                add("domain", strings(*ExitIpTestTargets.hosts.map { "full:$it" }.toTypedArray()))
            })
            rules.add(rule("direct").apply {
                add("domain", strings(*outboundNodes.map { "full:${it.spec.endpoint.host}" }.distinct().toTypedArray()))
            })
            rules.add(rule("direct").apply {
                add("ip", strings("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8",
                    "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10"))
            })
            val localDomains = strings(*outboundNodes.map { "full:${it.spec.endpoint.host}" }.distinct().toTypedArray())
            if (routingInboundTags.isNotEmpty()) {
                fun scopedRoutingRule(outbound: String) = rule(outbound).apply {
                    add("inboundTag", strings(*routingInboundTags.toTypedArray()))
                }
                settings.smartRoutingSettings.rules.filter { it.enabled }.forEach { smartRule ->
                    when (smartRule.type) {
                        // 旧版注入的国内规则仅用于存储迁移，不再参与路由。
                        SmartRoutingRuleType.DOMESTIC_DOMAIN,
                        SmartRoutingRuleType.DOMESTIC_IP -> Unit
                        SmartRoutingRuleType.CUSTOM_DOMAIN,
                        SmartRoutingRuleType.CUSTOM_IP,
                        SmartRoutingRuleType.CUSTOM_RULE -> {
                            val domains = smartRule.domains.ifEmpty {
                                if (smartRule.type == SmartRoutingRuleType.CUSTOM_DOMAIN) {
                                    smartRule.values
                                } else emptyList()
                            }.flatMap(::decodeRoutingRuleValues)
                            val ips = smartRule.ips.ifEmpty {
                                if (smartRule.type == SmartRoutingRuleType.CUSTOM_IP) {
                                    smartRule.values
                                } else emptyList()
                            }.flatMap(::decodeRoutingRuleValues)
                            // 与 v2rayNG 一样保留规则原顺序；HEV 不支持进程匹配，
                            // 因此 process 字段不下发，但其余条件仍按原规则生成。
                            rules.add(scopedRoutingRule(smartRule.effectiveOutboundTag).apply {
                                if (domains.isNotEmpty()) {
                                    add(
                                        "domain",
                                        strings(*domains.map(::normalizeXrayDomain).toTypedArray())
                                    )
                                }
                                if (ips.isNotEmpty()) {
                                    add("ip", strings(*ips.map(::normalizeXrayIp).toTypedArray()))
                                }
                                if (smartRule.ports.isNotBlank()) addProperty("port", smartRule.ports)
                                if (smartRule.network.isNotBlank()) addProperty("network", smartRule.network)
                                if (smartRule.protocols.isNotEmpty()) {
                                    add("protocol", strings(*smartRule.protocols.toTypedArray()))
                                }
                            })
                            if (
                                smartRule.effectiveOutboundTag == "direct" &&
                                ips.isEmpty() && smartRule.ports.isBlank() &&
                                smartRule.network.isBlank() && smartRule.protocols.isEmpty()
                            ) {
                                domains.forEach { localDomains.add(normalizeXrayDomain(it)) }
                            }
                        }
                    }
                }
            }
            base.add("dns", JsonObject().apply {
                addProperty("queryStrategy", resolveXrayDnsStrategy(
                    dnsSettings.remoteDomainStrategy,
                    ipFamilySettings
                ))
                addProperty("disableFallbackIfMatch", true)
                add("servers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("address", firstDnsAddress(
                            dnsSettings.directDns,
                            DnsSettings.DEFAULT_DIRECT_DNS
                        ))
                        addProperty("tag", "dns-bootstrap")
                        addProperty("skipFallback", true)
                        addProperty("queryStrategy", resolveXrayDnsStrategy(
                            dnsSettings.directDomainStrategy,
                            ipFamilySettings
                        ))
                        add("domains", localDomains)
                    })
                    if (dnsSettings.fakeDnsEnabled) {
                        add(JsonObject().apply {
                            addProperty("address", "fakedns")
                            addProperty("tag", "dns-fake")
                            addProperty("finalQuery", true)
                            addProperty("queryStrategy", resolveXrayDnsStrategy(
                                dnsSettings.remoteDomainStrategy,
                                ipFamilySettings
                            ))
                        })
                    }
                    add(JsonObject().apply {
                        addProperty("address", firstDnsAddress(
                            dnsSettings.remoteDns,
                            DnsSettings.DEFAULT_REMOTE_DNS
                        ))
                        addProperty("tag", "dns-remote")
                        addProperty("queryStrategy", resolveXrayDnsStrategy(
                            dnsSettings.remoteDomainStrategy,
                            ipFamilySettings
                        ))
                    })
                })
            })

            if (failoverEnabled) {
                // 代理流量交给 balancer；出站由服务按需预检后显式切换。
                rules.forEach { element ->
                    val rule = element.asJsonObject
                    if (rule.get("outboundTag")?.asString == "proxy") {
                        rule.remove("outboundTag")
                        rule.addProperty("balancerTag", FAILOVER_BALANCER_TAG)
                    }
                }
                rules.add(JsonObject().apply {
                    addProperty("type", "field")
                    addProperty("balancerTag", FAILOVER_BALANCER_TAG)
                    add("inboundTag", strings(*routingInboundTags.toTypedArray()))
                    addProperty("network", "tcp,udp")
                })
            }
        }
        // The first outbound is the default proxy. A catch-all rule here would
        // prevent IPIfNonMatch from resolving domains for the SMART geo-IP rules.
        base.add("routing", JsonObject().apply {
            addProperty(
                "domainStrategy",
                if (failoverEnabled) "IPOnDemand"
                else request.settings?.smartRoutingSettings?.domainStrategy?.xrayValue ?: "AsIs"
            )
            add("rules", rules)
            if (failoverEnabled) {
                add("balancers", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("tag", FAILOVER_BALANCER_TAG)
                        add("selector", strings(FAILOVER_OUTBOUND_PREFIX))
                        // App 在预检通过后显式覆盖目标；不启用 Observatory 周期探测。
                        add("strategy", JsonObject().apply { addProperty("type", "roundRobin") })
                    })
                })
            }
        })
        return base.toString()
    }

    internal fun failoverOutboundTag(index: Int): String = "$FAILOVER_OUTBOUND_PREFIX$index"

    private fun failoverProbeInboundTag(index: Int): String = "vpn-failover-probe-in-$index"

    private const val FAILOVER_BALANCER_TAG = "vpn-failover"
    private const val FAILOVER_OUTBOUND_PREFIX = "vpn-failover-node-"

    private fun rule(outbound: String) = JsonObject().apply {
        addProperty("type", "field")
        addProperty("outboundTag", outbound)
    }
    private fun strings(vararg values: String) = JsonArray().apply { values.forEach(::add) }

    private fun normalizeXrayDomain(value: String): String {
        val normalized = normalizeRoutingRuleValue(value)
        return if (normalized.substringBefore(':').lowercase() in setOf(
                "domain", "full", "regexp", "keyword", "geosite"
            )
        ) {
            normalized
        } else {
            "domain:$normalized"
        }
    }

    private fun normalizeXrayIp(value: String): String {
        val normalized = normalizeRoutingRuleValue(value)
        return when (normalized.lowercase()) {
            // v2rayNG 将这两个常用标签指向体积更小的专用数据库文件。
            "geoip:cn" -> "ext:geoip-only-cn-private.dat:cn"
            "geoip:private" -> "ext:geoip-only-cn-private.dat:private"
            else -> normalized
        }
    }

    private fun firstDnsAddress(value: String, fallback: String): String =
        DnsSettings.normalizeServerList(value)
            ?.lineSequence()
            ?.firstOrNull()
            ?: fallback

    private fun resolveXrayDnsStrategy(
        strategy: DnsDomainStrategy,
        ipFamilySettings: IpFamilyRoutingSettings
    ): String = when (ipFamilySettings.resolveDnsStrategy(strategy)) {
        DnsDomainStrategy.IPV4_ONLY -> "UseIPv4"
        DnsDomainStrategy.IPV6_ONLY -> "UseIPv6"
        DnsDomainStrategy.PREFER_IPV6 -> "UseIPv6v4"
        DnsDomainStrategy.PREFER_IPV4 -> "UseIPv4v6"
        DnsDomainStrategy.AUTO -> ipFamilySettings.xrayTargetStrategy()
    }
}
