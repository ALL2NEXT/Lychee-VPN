package io.github.all2next.vpn.core.engine

import com.google.gson.JsonParser
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.engine.singbox.SingBoxConfigGenerator
import io.github.all2next.vpn.core.engine.xray.XrayConfigGenerator
import io.github.all2next.vpn.modules.subscription.importer.*
import io.github.all2next.vpn.shared.model.*
import io.github.all2next.vpn.shared.model.protocol.*
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ProtocolPipelineTest {
    private fun nodes(value: String) = SubscriptionConverter.nodes(LocalSubscriptionContent(SubscriptionTextNormalizer.fragments(value)))
    private fun spec(link: String) = ProtocolInput.uri(link).normalize()
    private val uuid = "11111111-1111-4111-8111-111111111111"

    @Test fun sanitizedSubscriptionUsesTheSameSpecInEveryAdapter() {
        val content = requireNotNull(javaClass.getResource("/protocol/sanitized-92.txt")).readText()
        val nodes = nodes(content)
        assertEquals(92, nodes.size)
        assertEquals(mapOf(NodeType.ANYTLS to 68, NodeType.SHADOWSOCKS to 11, NodeType.VLESS to 5,
            NodeType.HYSTERIA2 to 5, NodeType.VMESS to 2, NodeType.TROJAN to 1), nodes.groupingBy { it.type }.eachCount())
        val registry = CoreBackends.registry
        nodes.forEachIndexed { index, node ->
            val n = index + 1
            assertEquals("fixture-$n", node.name)
            val spec = node.spec
            assertEquals(spec, NodeSpecCodec.decode(NodeSpecCodec.encode(spec)))
            if (n == 22) {
                assertTrue(registry.backend(ProxyCore.SING_BOX).supports(node))
                val failure = assertThrows(CoreSelectionFailure::class.java) { registry.resolve(node) }
                assertTrue(failure.message.orEmpty().contains("allowInsecure"))
            } else {
                val expected = if (node.type == NodeType.VLESS) ProxyCore.XRAY else ProxyCore.SING_BOX
                assertEquals(expected, registry.resolve(node).id)
            }
            if (n in listOf(19, 21, 22, 23, 92)) {
                assertEquals(true, spec.security.insecure)
                assertFalse(CoreCompatibility.evaluate(spec, ProxyCore.XRAY).supported)
            }
            if (n == 6) assertEquals("2001:db8::6", spec.endpoint.host)
            if (n == 10) assertEquals("2022-blake3-aes-128-gcm", (spec.protocol as Shadowsocks).method)
            val independent = node.copy(rawLink = "unavailable")
            ProxyCore.entries.filter { registry.backend(it).supports(node) }.forEach { id ->
                val sing = id == ProxyCore.SING_BOX
                val config = if (sing) SingBoxConfigGenerator().generateTestConfig(independent, 20800)
                    else XrayConfigGenerator().generateTestConfig(independent, 20800)
                val outbound = JsonParser.parseString(config).asJsonObject.getAsJsonArray("outbounds")[0].asJsonObject
                if (n in 24..91) {
                    assertEquals("30s", outbound["idle_session_check_interval"].asString)
                    assertEquals("30s", outbound["idle_session_timeout"].asString)
                    assertEquals(0, outbound["min_idle_session"].asInt)
                }
                if (n == 7) {
                    val stream = outbound.getAsJsonObject("streamSettings")
                    assertEquals("reality", stream["security"].asString)
                    assertEquals(spec.transport!!.mode, stream.getAsJsonObject("xhttpSettings")["mode"].asString)
                }
                val directory = File(if (sing) "build/singbox-config-fixtures" else "build/native-config-fixtures")
                directory.mkdirs()
                File(directory, "sanitized-$n.json").writeText(config)
            }
        }
    }

    @Test fun directImportAcrossFourFormats() {
        val common = "vless://$uuid@edge.example:443?security=tls&packetEncoding=xudp&encryption=none&sni=edge.example&type=ws&path=%2Fa"
        val values = listOf(common,
            """proxies:
              - {type: vless, server: edge.example, port: 443, uuid: $uuid, encryption: none, tls: true, sni: edge.example, network: ws, ws-opts: {path: /a}}""",
            """{"type":"vless","server":"edge.example","server_port":443,"uuid":"$uuid","encryption":"none","tls":{"enabled":true,"server_name":"edge.example"},"transport":{"type":"ws","path":"/a"}}""",
            """{"protocol":"vless","settings":{"address":"edge.example","port":443,"id":"$uuid"},"streamSettings":{"network":"ws","wsSettings":{"path":"/a"},"security":"tls","tlsSettings":{"serverName":"edge.example"}}}""")
        val specs = values.map { nodes(it).single().spec }
        assertEquals(SourceFormat.entries.take(4), specs.map { it.source.format })
        specs.forEach { assertEquals(specs.first(), it.copy(source = specs.first().source)) }
    }

    @Test fun durationsAliasesAndInvalidRecords() {
        val base = "anytls://p%40ss+%3A@edge.example:443?"
        val any = spec(base + "idle_session_timeout=1m30s&idleSessionCheckInterval=1.5&min-idle-session=0&custom=abc")
        val p = any.protocol as AnyTls
        assertEquals("p@ss+:", p.password)
        assertEquals("90s", p.timeout!!.config())
        assertEquals("1500ms", p.checkInterval!!.config())
        assertEquals("abc", any.source.unknown["custom"])
        assertNull((spec(base).protocol as AnyTls).minIdle)
        for (bad in listOf("idle_session_timeout=-1", "idle_session_timeout=30x", "sni=a&serverName=b",
            "insecure=maybe", "sni=a&sni=b", "min_idle_session=bad")) {
            assertTrue(runCatching { spec(base + bad) }.isFailure)
            assertEquals(1, nodes(base + bad + "\n" + base + "min_idle_session=0").size)
        }
        val hy = spec("hy2://test@[2001:db8::1]:443,1000-2000?up=1Gbps&hopInterval=30").protocol as Hysteria2
        assertEquals(1000, hy.upMbps)
        assertEquals("30s", hy.hop!!.config())
        assertTrue(NodeValidator.errors(spec("ss://2022-blake3-aes-128-gcm:bad@host.example:443")).contains("ss2022.key"))
    }

    @Test fun compressedContentAndStructuredDiagnostics() {
        val raw = "socks://edge.example:1080"
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bytes).use { it.write(raw.toByteArray()) }
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
        assertEquals(raw, nodes(encoded).single().rawLink)
        val report = SubscriptionConverter.read(LocalSubscriptionContent(listOf(
            """{"type":"socks","detour":"next","server":"edge.example","server_port":1080}""",
            "anytls://test@edge.example:443?idle_session_timeout=oops", raw)))
        assertEquals(1, report.nodes.size)
        assertTrue(report.issues.any { it.code == "INVALID_DURATION" })
        assertTrue(report.issues.any { it.field == "outbound.reference" })
        assertFalse(report.issues.toString().contains("test@"))
    }

    @Test fun multiplexIsScopedToItsSourceCore() {
        val node = nodes("""{"type":"vless","server":"edge.example","server_port":443,"uuid":"$uuid",
            "multiplex":{"enabled":true,"max_streams":4}}""").single()
        assertFalse(CoreCompatibility.evaluate(node.spec, ProxyCore.XRAY).supported)
        val config = JsonParser.parseString(SingBoxConfigGenerator().generateTestConfig(node)).asJsonObject
        val mux = config.getAsJsonArray("outbounds")[0].asJsonObject.getAsJsonObject("multiplex")
        assertEquals(4, mux["max_streams"].asInt)
        assertEquals(node.spec.extensions, spec(node.rawLink).extensions)
    }

    @Test fun additionalNativeFixtures() {
        val keys = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        fun encode(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)
        val key = encode(keys.private.encoded)
        val pub = encode(keys.public.encoded)
        val warp = nodes("masque://$key@edge.example:443?public_key=$pub&ip=192.0.2.1").single()
        val xray = XrayConfigGenerator().generateTestConfig(warp, 20800)
        val outbound = JsonParser.parseString(xray).asJsonObject.getAsJsonArray("outbounds")[0]
        val roundTrip = nodes(outbound.toString()).single()
        assertTrue(warp.spec.protocol == roundTrip.spec.protocol)
        val xr = File("build/native-config-fixtures").apply { mkdirs() }
        File(xr, "warp-generated.json").writeText(xray)
        val dir = File("build/singbox-config-fixtures").apply { mkdirs() }
        assertEquals(ProxyCore.SING_BOX, CoreBackends.registry.resolve(warp).id)
        val generator = SingBoxConfigGenerator()
        val config = generator.generateTestConfig(warp, 20800)
        val endpoint = JsonParser.parseString(config).asJsonObject.getAsJsonArray("endpoints").single().asJsonObject
        assertEquals("masque-client", endpoint["type"].asString)
        assertEquals("192.0.2.1/32", endpoint.getAsJsonArray("address").single().asString)
        assertEquals(2, endpoint["version"].asInt)
        assertFalse(endpoint["capsule_include_context_id"].asBoolean)
        assertEquals("cf-connect-ip", endpoint.getAsJsonObject("headers")["Cf-Connect-Proto"].asString)
        val pin = java.security.MessageDigest.getInstance("SHA-256").digest(keys.public.encoded)
        assertEquals(encode(pin), endpoint.getAsJsonObject("tls").getAsJsonArray("certificate_public_key_sha256").single().asString)
        File(dir, "warp-generated.json").writeText(config)
        val local = LocalSocksEndpoint.unauthenticated(20800)
        File(dir, "warp-vpn.json").writeText(generator.generateConfig(
            listOf(warp), warp.id, ProxyMode.GLOBAL, internalSocksEndpoint = local
        ))
        File(dir, "warp-batch.json").writeText(generator.generateUrlTestBatchConfig(listOf(warp), listOf(local)))
        val extra = mapOf(
            "nondefault-time" to "anytls://test@edge.example:443?idle_session_timeout=75&idle_session_check_interval=45s&min_idle_session=1",
            "hopping" to "hy2://test@[2001:db8::1]:443,5000-6000?hopInterval=30s&up=30Mbps&down=80Mbps",
            "plugin" to "ss://YWVzLTEyOC1nY206dGVzdA@edge.example:443?plugin=obfs-local%3Bobfs%3Dhttp%3Bobfs-host%3Dedge.example",
            "socks4a" to "socks4a://edge.example:1080",
            "http" to "http://edge.example:8080",
            "naive-android" to "naive+https://user:test@edge.example:443"
        )
        for ((name, link) in extra) {
            val node = nodes(link).single()
            val config = SingBoxConfigGenerator().generateTestConfig(node, 20800)
            if (name == "hopping") {
                val proxy = JsonParser.parseString(config).asJsonObject.getAsJsonArray("outbounds")[0].asJsonObject
                assertEquals(listOf("443:443", "5000:6000"), proxy.getAsJsonArray("server_ports").map { it.asString })
            }
            File(dir, "extra-$name.json").writeText(config)
        }
    }

    @Test fun coreRestrictionsAndChains() {
        val link = "vless://$uuid@edge.example:443?"
        assertFalse(CoreCompatibility.evaluate(spec(link), ProxyCore.XRAY, version = "0.0.0").supported)
        assertFalse(CoreCompatibility.evaluate(spec("hy2://test@edge.example:443"), ProxyCore.SING_BOX, features = emptySet()).supported)
        assertFalse(CoreCompatibility.evaluate(spec(link + "type=http"), ProxyCore.XRAY).supported)
        assertFalse(CoreCompatibility.evaluate(spec(link + "type=xhttp"), ProxyCore.SING_BOX).supported)
        assertFalse(CoreCompatibility.evaluate(spec(link + "security=tls&pcs=ab"), ProxyCore.SING_BOX).supported)
        assertTrue(nodes("""{"type":"socks","server":"edge.example","server_port":1080,"detour":"other"}""").isEmpty())
        assertTrue(nodes("""{"protocol":"socks","settings":{"address":"edge.example","port":1080},"proxySettings":{"tag":"other"}}""").isEmpty())
    }
}
