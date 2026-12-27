package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.PolicyPool
import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.modules.subscription.importer.toStandardUris
import android.app.Application
import android.net.Uri
import io.github.all2next.vpn.BuildConfig
import com.google.gson.JsonParser
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.platform.vpn.vpnTunnelSpec
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.DnsDomainStrategy
import io.github.all2next.vpn.shared.model.DnsSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.SmartRoutingRuleAction
import io.github.all2next.vpn.shared.model.SmartRoutingRuleType
import io.github.all2next.vpn.shared.model.SmartRoutingSettings
import io.github.all2next.vpn.modules.subscription.SubscriptionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SingBoxGeneratedConfigTest {
    private val generator = SingBoxConfigGenerator()
    private val uuid = "11111111-1111-1111-1111-111111111111"
    private val echConfig = "AEn+DQBFKwAgACABWIHUGj4u+PIggYXcR5JF0gYk3dCRioBW8uJq9H4mKAAIAAEAAQABAANAEnB1YmxpYy50bHMtZWNoLmRldgAA"
    private val smartRoutingSettings = SmartRoutingSettings(rules = listOf(
        SmartRoutingSettings.custom(
            name = "CN domains",
            type = SmartRoutingRuleType.CUSTOM_DOMAIN,
            action = SmartRoutingRuleAction.DIRECT,
            values = listOf("geosite:cn")
        )
    ))

    private fun node(uri: String): Node = requireNotNull(SubscriptionParser().parseNodeLink(uri))

    private fun outbound(node: Node) = JsonParser.parseString(
        generator.generateTestConfig(node, 20800)
    ).asJsonObject.getAsJsonArray("outbounds")[0].asJsonObject

    private fun smartConfig(node: Node): String = generator.generateConfig(
        PolicyPool.single(node),
        proxyMode = ProxyMode.SMART,
        internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800),
        smartRoutingSettings = smartRoutingSettings,
        ruleSetDirectory = File("src/main/assets/rule-sets")
    )

    private fun export(name: String, node: Node) {
        val directory = File("build/singbox-config-fixtures").apply { mkdirs() }
        File(directory, "$name-probe.json").writeText(generator.generateTestConfig(node, 20800))
        File(directory, "$name-vpn.json").writeText(generator.generateConfig(
            PolicyPool.single(node), proxyMode = ProxyMode.GLOBAL,
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800)
        ))
        File(directory, "$name-smart-vpn.json").writeText(smartConfig(node))
    }

    @Test
    fun remoteRuleSetsUseAnExplicitDirectHttpClientOnlyWhenMissingLocally() {
        val sample = node("socks://proxy.example:1080#sample")
        val url = "https://rules.example/geosite-cn.srs"
        val config = generator.generateConfig(
            PolicyPool.single(sample), proxyMode = ProxyMode.SMART,
            internalSocksEndpoint = LocalSocksEndpoint.unauthenticated(20800),
            smartRoutingSettings = smartRoutingSettings, ruleSetUrls = mapOf("geosite-cn" to url)
        )
        fun ruleSet(json: String) = JsonParser.parseString(json).asJsonObject
            .getAsJsonObject("route").getAsJsonArray("rule_set").single().asJsonObject
        val remote = ruleSet(config)
        assertEquals("remote", remote["type"].asString)
        assertEquals(url, remote["url"].asString)
        assertFalse(remote.has("download_detour"))
        val client = remote.getAsJsonObject("http_client")
        assertEquals("dns-direct", client["domain_resolver"].asString)
        assertFalse(client.has("detour"))
        val local = ruleSet(smartConfig(sample))
        assertEquals("local", local["type"].asString)
        assertFalse(local.has("http_client"))
        val directory = File("build/remote-rule-set-fixtures").apply { mkdirs() }
        File(directory, "singbox-version.txt").writeText(BuildConfig.SING_BOX_CORE_VERSION)
        File(directory, "smart.json").writeText(config)
    }

    @Test
    fun exitIpChecksPrecedeSmartDirectRules() {
        val node = node("socks://proxy.example:1080#sample")
        val config = JsonParser.parseString(smartConfig(node)).asJsonObject
        val rules = config.getAsJsonObject("route").getAsJsonArray("rules").map { it.asJsonObject }
        val index = rules.indexOfFirst { candidate ->
            candidate.getAsJsonArray("domain")?.any { it.asString == "ipwho.is" } == true
        }
        assertTrue(index >= 0)
        assertEquals("proxy", rules[index].get("outbound").asString)
        val domesticIndex = rules.indexOfFirst { candidate ->
            candidate.getAsJsonArray("rule_set")?.any { it.asString == "geosite-cn" } == true
        }
        assertTrue(domesticIndex > index)
    }

    @Test
    fun dnsPoliciesRemainIndependentFromDualStackTunnelAndFakeIp() {
        val sample = node("socks://proxy.example:1080#sample")
        val dnsSettings = DnsSettings(
            remoteDomainStrategy = DnsDomainStrategy.PREFER_IPV6,
            directDomainStrategy = DnsDomainStrategy.IPV4_ONLY,
            serverDomainStrategy = DnsDomainStrategy.PREFER_IPV4,
            fakeDnsEnabled = true
        )
        val config = JsonParser.parseString(generator.generateConfig(
            PolicyPool.single(sample),
            ProxyMode.GLOBAL,
            dnsSettings = dnsSettings,
            coreTun = vpnTunnelSpec()
        )).asJsonObject

        val tun = config.getAsJsonArray("inbounds").map { it.asJsonObject }
            .single { it["type"].asString == "tun" }
        assertEquals(
            listOf("172.19.0.1/30", "fdfe:dcba:9876::1/126"),
            tun.getAsJsonArray("address").map { it.asString }
        )
        val dns = config.getAsJsonObject("dns")
        assertEquals("prefer_ipv6", dns["strategy"].asString)
        val servers = dns.getAsJsonArray("servers").map { it.asJsonObject }
        val fakeIp = servers.single { it["tag"].asString == "dns-fake" }
        assertEquals("198.18.0.0/15", fakeIp["inet4_range"].asString)
        assertEquals("fc00::/18", fakeIp["inet6_range"].asString)
        for (tag in listOf("dns-direct", "dns-remote")) {
            val resolver = servers.single { it["tag"].asString == tag }
                .getAsJsonObject("domain_resolver")
            assertEquals("prefer_ipv4", resolver["strategy"].asString)
        }
        val routeResolver = config.getAsJsonObject("route")
            .getAsJsonObject("default_domain_resolver")
        assertEquals("ipv4_only", routeResolver["strategy"].asString)
    }

    @Test
    fun singleStackEndpointsNeverLoosenDualStackTunnelOrFallBackToDirect() {
        val ipv4Node = node("socks://192.0.2.10:1080#IPv4%20endpoint")
        val ipv6Node = node("socks://[2001:db8::10]:1080#IPv6%20endpoint")
        val pool = buildPolicyPool(listOf(ipv4Node, ipv6Node))
        val routing = SmartRoutingSettings(rules = listOf(
            SmartRoutingSettings.custom(
                "IPv4 target", SmartRoutingRuleType.CUSTOM_IP,
                SmartRoutingRuleAction.PROXY, listOf("203.0.113.0/24")
            ),
            SmartRoutingSettings.custom(
                "IPv6 target", SmartRoutingRuleType.CUSTOM_IP,
                SmartRoutingRuleAction.PROXY, listOf("2001:db8:abcd::/48")
            )
        ))
        val tunnel = vpnTunnelSpec()
        val config = JsonParser.parseString(generator.generateConfig(
            pool,
            ProxyMode.GLOBAL,
            smartRoutingSettings = routing,
            coreTun = tunnel
        )).asJsonObject

        assertEquals(
            listOf("0.0.0.0/0", "::/0"),
            tunnel.routes.map { it.cidr }
        )
        val route = config.getAsJsonObject("route")
        assertEquals("proxy", route["final"].asString)
        val rules = route.getAsJsonArray("rules").map { it.asJsonObject }
        for (target in listOf("203.0.113.0/24", "2001:db8:abcd::/48")) {
            val rule = rules.single { target in it.stringValues("ip_cidr") }
            assertEquals("proxy", rule["outbound"].asString)
        }

        val bootstrapCidrs = setOf("192.0.2.10/32", "2001:db8::10/128")
        val directRules = rules.filter { it["outbound"]?.asString == "direct" }
        assertTrue(directRules.any { it["ip_is_private"]?.asBoolean == true })
        for (rule in directRules.filterNot { it["ip_is_private"]?.asBoolean == true }) {
            val cidrs = rule.stringValues("ip_cidr")
            assertTrue(cidrs.isNotEmpty() && cidrs.all(bootstrapCidrs::contains))
        }
        assertFalse(rules.any {
            it["outbound"]?.asString == "direct" &&
                it.stringValues("ip_cidr").any { cidr -> cidr == "0.0.0.0/0" || cidr == "::/0" }
        })
        val outbounds = config.getAsJsonArray("outbounds").map { it.asJsonObject }
        for (group in outbounds.filter { it["type"]?.asString in setOf("selector", "urltest") }) {
            assertFalse("direct" in group.stringValues("outbounds"))
        }
    }

    private fun com.google.gson.JsonObject.stringValues(name: String): List<String> =
        getAsJsonArray(name)?.map { it.asString }.orEmpty()

    @Test
    fun shadowsocksCredentialsSurviveSubscriptionImportAndConfigurationGeneration() {
        val node = SubscriptionParser().parseSubscription("""
            proxies:
              - { name: Sample, type: ss, server: ss.example.com, port: 8388,
                  cipher: aes-128-gcm, password: "password:with@symbols+/%" }
        """.trimIndent()).single()
        val config = JsonParser.parseString(generator.generateTestConfig(node, 20800)).asJsonObject
        val outbound = config.getAsJsonArray("outbounds")[0].asJsonObject
        assertEquals("aes-128-gcm", outbound.get("method").asString)
        assertEquals("password:with@symbols+/%", outbound.get("password").asString)
        export("shadowsocks", node)
    }

    @Test
    fun exportsLocallySuppliedSubscriptionForNativeValidation() {
        // Private subscription data stays outside tracked test resources.
        val source = System.getenv("TEST_SUBSCRIPTION_FILE")?.let(::File) ?: return
        val nodes = SubscriptionParser().parseSubscription(source.readText())
        assertTrue("The supplied subscription must contain nodes", nodes.isNotEmpty())
        nodes.forEachIndexed { index, node ->
            export("reference-$index", node)
        }
    }

    @Test
    fun echSurvivesYamlAndUriConversion() {
        val sample = SubscriptionParser().parseSubscription("""
            proxies:
              - name: ECH
                type: vless
                server: edge.example.com
                port: 443
                uuid: $uuid
                tls: true
                servername: inner.example.com
                network: ws
                client-fingerprint: chrome
                ws-opts: { path: /ws, headers: { Host: edge.example.com } }
                ech-opts: { enable: true, config: "$echConfig" }
        """.trimIndent()).single()
        val tls = outbound(sample).getAsJsonObject("tls")
        val config = tls.getAsJsonObject("ech").getAsJsonArray("config").joinToString("\n") { it.asString }
        assertEquals(echConfig, normalizeEchConfig(config))
        export("ech-inline", sample)
    }

    @Test
    fun literalBase64PlusIsPreservedAndPemIsAccepted() {
        val parameters = ProtocolInput.uri("vless://$uuid@edge.example.com:443?ech=$echConfig").query
        assertEquals(echConfig, Parameters(parameters).ech()!!.config)
        val pem = "-----BEGIN ECH CONFIGS-----\n$echConfig\n-----END ECH CONFIGS-----"
        assertEquals(echConfig, normalizeEchConfig(pem))
    }

    @Test
    fun vmessKeepsEchAndJsonTlsArrays() {
        val sample = SubscriptionParser().parseSubscription("""
            proxies:
              - { name: VMess ECH, type: vmess, server: edge.example.com, port: 443,
                  uuid: "$uuid", tls: true, network: ws, alpn: [h2, http/1.1],
                  client-fingerprint: chrome, ech-opts: { enable: true, config: "$echConfig" } }
        """.trimIndent()).single()
        val tls = outbound(sample).getAsJsonObject("tls")
        assertEquals(listOf("h2", "http/1.1"), tls.getAsJsonArray("alpn").map { it.asString })
        assertTrue(tls.getAsJsonObject("ech").get("enabled").asBoolean)
        export("vmess-ech", sample)
    }

    @Test
    fun disabledEchIsNotEnabledByAnExistingConfig() {
        val sample = node("trojan://secret@edge.example.com:443?echEnabled=false&echConfigList=$echConfig")
        assertFalse(outbound(sample).getAsJsonObject("tls").has("ech"))
    }

    @Test
    fun shadowsocksPlainAndLegacyCredentialsPreservePasswordDelimiters() {
        val credentials = "aes-256-gcm:secret@with:delimiter"
        assertEquals(credentials, ProtocolInput.uri("ss://${Uri.encode(credentials)}@ss.example.com:8388").userInfo)
        val legacy = java.util.Base64.getEncoder().encodeToString("$credentials@ss.example.com:8388".toByteArray())
        assertEquals(credentials, ProtocolInput.uri("ss://" + legacy).userInfo)
    }

    @Test
    fun certificateFingerprintsAreNotConfusedWithBrowserFingerprints() {
        val link = io.github.all2next.vpn.modules.subscription.importer.SubscriptionConverter.toStandardUris("""
            proxies:
              - { name: Certificate, type: trojan, server: edge.example.com, port: 443,
                  password: secret, fingerprint: "${"ab".repeat(32)}", client-fingerprint: chrome }
        """.trimIndent()).single()
        val uri = Uri.parse(link)
        assertEquals("chrome", uri.getQueryParameter("fp"))
        assertEquals("ab".repeat(32), uri.getQueryParameter("pinSHA256"))
    }

    @Test
    fun echDnsQueriesBootstrapDirectlyBeforeProxyIsAvailable() {
        val sample = node("vless://$uuid@edge.example.com:443?security=tls&sni=inner.example.com&echEnabled=true&echQueryServerName=public.example.com")
        val json = JsonParser.parseString(generator.generateConfig(
            PolicyPool.single(sample), ProxyMode.GLOBAL
        )).asJsonObject
        val rule = json.getAsJsonObject("dns").getAsJsonArray("rules")[0].asJsonObject
        assertEquals("dns-direct", rule.get("server").asString)
        assertEquals("public.example.com", rule.getAsJsonArray("domain")[0].asString)
        assertFalse(rule.has("query_type"))
        assertTrue(json.getAsJsonObject("dns").getAsJsonArray("rules").none { it.asJsonObject.has("strategy") })
        val resolver = json.getAsJsonObject("route").getAsJsonObject("default_domain_resolver")
        assertEquals("dns-direct", resolver["server"].asString)
        assertFalse(resolver.has("strategy"))
        assertFalse(outbound(sample).getAsJsonObject("tls").getAsJsonObject("ech").has("config"))
        export("ech-dns", sample)
    }

    @Test
    fun echCustomDnsIsPreserved() {
        val sample = node("trojan://secret@edge.example.com:443?sni=inner.example.com&ech=" +
            Uri.encode("public.example.com+https://1.1.1.1/dns-query"))
        val config = JsonParser.parseString(generator.generateTestConfig(sample, 20800)).asJsonObject
        val dns = config.getAsJsonObject("dns")
        val tag = dns.getAsJsonArray("rules")[0].asJsonObject.get("server").asString
        val server = dns.getAsJsonArray("servers").first { it.asJsonObject.get("tag").asString == tag }.asJsonObject
        assertEquals("1.1.1.1", server.get("server").asString)
        assertFalse(server.has("detour"))
        export("ech-custom-dns", sample)
    }

    @Test
    fun realityDefaultsToTheRequiredUtlsFingerprint() {
        val sample = node("vless://$uuid@edge.example.com:443?security=reality&pbk=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE&sid=abcd&sni=public.example.com")
        assertEquals("chrome", outbound(sample).getAsJsonObject("tls").getAsJsonObject("utls").get("fingerprint").asString)
        export("reality", sample)
    }

    @Test
    fun quicProtocolsDoNotReceiveTcpUtlsAndHopIntervalUsesADuration() {
        val hy = node("hy2://secret@edge.example.com:443?fp=chrome&hopInterval=30&echEnabled=true")
        val tuic = node("tuic://$uuid:secret@edge.example.com:443?fp=chrome")
        assertFalse(outbound(hy).getAsJsonObject("tls").has("utls"))
        assertFalse(outbound(tuic).getAsJsonObject("tls").has("utls"))
        assertEquals("30s", outbound(hy).get("hop_interval").asString)
        export("hysteria2", hy)
        export("tuic", tuic)
    }

    @Test
    fun wireguardUsesTheNewEndpointFormatInEveryConfiguration() {
        val key = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
        val link = "wireguard://${Uri.encode(key)}@wg.example.com:51820?publickey=${Uri.encode(key)}&address=10.0.0.2%2F32&reserved=1,2,3"
        val sample = node(link)
        val config = JsonParser.parseString(generator.generateTestConfig(sample, 20800)).asJsonObject
        assertFalse(config.getAsJsonArray("outbounds").any { it.asJsonObject.get("type").asString == "wireguard" })
        val endpoint = config.getAsJsonArray("endpoints")[0].asJsonObject
        assertEquals("10.0.0.2/32", endpoint.getAsJsonArray("address")[0].asString)
        val peer = endpoint.getAsJsonArray("peers").single().asJsonObject
        assertEquals("wg.example.com", peer["address"].asString)
        assertFalse(peer.has("allowed_ips"))
        export("wireguard", sample)

        val restricted = node("$link&allowed_ips=192.0.2.0%2F24")
        val restrictedConfig = JsonParser.parseString(generator.generateTestConfig(restricted, 20800)).asJsonObject
        val restrictedPeer = restrictedConfig.getAsJsonArray("endpoints").single().asJsonObject
            .getAsJsonArray("peers").single().asJsonObject
        assertEquals("192.0.2.0/24", restrictedPeer.getAsJsonArray("allowed_ips").single().asString)
        export("wireguard-restricted", restricted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedTransportCannotSilentlyBecomeTcp() {
        outbound(node("vless://$uuid@edge.example.com:443?type=xhttp"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun realityAndEchCannotBeCombined() {
        outbound(node("vless://$uuid@edge.example.com:443?security=reality&echEnabled=true"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedEchCannotBeSilentlyDropped() {
        outbound(node("trojan://secret@edge.example.com:443?echConfigList=invalid"))
    }

    @Test
    fun exportsOtherSupportedProtocolsForNativeStartup() {
        listOf(
            "trojan" to "trojan://secret@edge.example.com:443?type=grpc&serviceName=tunnel",
            "vless" to "vless://$uuid@edge.example.com:443?security=tls&type=httpupgrade&path=%2Ftunnel",
            "hysteria" to "hysteria://edge.example:443?auth=test&upmbps=10&downmbps=50",
            "anytls" to "anytls://secret@edge.example.com:443?idle_session_timeout=30s&echEnabled=true",
            "socks" to "socks5://user:pass%3Aword@edge.example.com:1080",
            "https" to "https://user:pass%3Aword@edge.example.com:443?echEnabled=true"
        ).forEach { (name, uri) -> export(name, node(uri)) }
    }
}
