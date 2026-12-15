package io.github.all2next.vpn.shared.model.protocol

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonParser
import io.github.all2next.vpn.shared.model.NodeType

internal data class Endpoint(val host: String, val port: Int)

internal sealed interface ProtocolOptions {
    data class Vless(val uuid: String, val flow: String?, val encryption: String?, val packetEncoding: String?) : ProtocolOptions
    data class Vmess(val uuid: String, val alterId: Int?, val cipher: String?, val padding: Boolean?,
        val authenticatedLength: Boolean?, val packetEncoding: String?) : ProtocolOptions
    data class Trojan(val password: String, val flow: String?) : ProtocolOptions
    data class Shadowsocks(val method: String, val password: String, val plugin: String?,
        val pluginOptions: String?, val udpOverTcp: Boolean?, val network: String?) : ProtocolOptions
    data class AnyTls(val password: String, val checkInterval: TimeSpan?, val timeout: TimeSpan?,
        val minIdle: Int?) : ProtocolOptions
    data class Hysteria(val auth: String?, val authBase64: String?, val ports: List<String>,
        val hop: TimeSpan?, val upMbps: Int?, val downMbps: Int?, val obfs: String?, val network: String?) : ProtocolOptions
    data class Hysteria2(val password: String, val ports: List<String>, val hop: TimeSpan?,
        val upMbps: Int?, val downMbps: Int?, val obfs: String?, val obfsPassword: String?,
        val network: String?, val udpIdle: TimeSpan?) : ProtocolOptions
    data class Tuic(val uuid: String, val password: String?, val congestion: String?, val relay: String?,
        val network: String?, val heartbeat: TimeSpan?, val zeroRtt: Boolean?, val udpStream: Boolean?) : ProtocolOptions
    data class WireGuard(val privateKey: String, val publicKey: String, val addresses: List<String>,
        val allowed: List<String>, val preShared: String?, val reserved: List<Int>?, val mtu: Int?,
        val workers: Int?, val keepalive: Int?) : ProtocolOptions
    data class Socks(val version: String, val username: String?, val password: String?, val udpOverTcp: Boolean?) : ProtocolOptions
    data class Http(val username: String?, val password: String?, val host: String?, val path: String?) : ProtocolOptions
    data class Naive(val username: String?, val password: String?, val concurrency: Int?, val quic: Boolean?,
        val congestion: String?, val udpOverTcp: Boolean?) : ProtocolOptions
    data class Masque(val profile: String?, val privateKey: String, val publicKey: String, val addresses: List<String>,
        val dns: List<String>, val host: String?, val path: String?) : ProtocolOptions
}

internal data class TimeSpan(val nanos: Long) {
    fun config(): String = when {
        nanos % 1_000_000_000L == 0L -> (nanos / 1_000_000_000).toString() + "s"
        nanos % 1_000_000L == 0L -> (nanos / 1_000_000).toString() + "ms"
        else -> nanos.toString() + "ns"
    }
    fun seconds(): Long {
        require(nanos % 1_000_000_000L == 0L) { "INVALID_DURATION: seconds" }
        return nanos / 1_000_000_000
    }
}

internal enum class Network { TCP, WS, HTTP, GRPC, HTTPUPGRADE, XHTTP, KCP, QUIC }
internal data class TransportOptions(
    val network: Network, val hosts: List<String>, val path: String?, val header: String?,
    val service: String?, val authority: String?, val mode: String?, val method: String?,
    val earlyData: Int?, val earlyHeader: String?, val idle: TimeSpan?, val ping: TimeSpan?,
    val permit: Boolean?, val seed: String?, val quicSecurity: String?, val key: String?,
    val xrayExtra: String?
)
internal enum class Security { NONE, TLS, REALITY }
internal data class Reality(val publicKey: String?, val shortId: String?, val spiderX: String?)
internal data class Ech(val config: String?, val queryServerName: String?, val dnsServer: String?, val force: String?)
internal data class SecurityOptions(
    val kind: Security, val sni: String?, val alpn: List<String>, val fingerprint: String?,
    val insecure: Boolean?, val ca: String?, val publicKeyPins: List<String>, val certificatePin: String?,
    val verifyName: String?, val minVersion: String?, val maxVersion: String?, val reality: Reality?, val ech: Ech?
)

internal enum class SourceFormat { URI, CLASH, SING_BOX, XRAY, VMESS }
internal data class OriginalConfig(val format: SourceFormat, val content: String, val unknown: Map<String, String>) {
    override fun toString() = "OriginalConfig($format)"
}

internal data class SingBoxMux(val protocol: String?, val maxConnections: Int?, val minStreams: Int?,
    val maxStreams: Int?, val padding: Boolean?)
internal data class XrayMux(val concurrency: Int?, val xudpConcurrency: Int?, val xudpProxyUDP443: String?)
internal data class ExtensionOptions(val singBoxMux: SingBoxMux?, val xrayMux: XrayMux?)

internal data class NodeSpec(
    val endpoint: Endpoint, val type: NodeType, val protocol: ProtocolOptions,
    val transport: TransportOptions?, val security: SecurityOptions,
    val source: OriginalConfig, val unsupported: List<String>, val extensions: ExtensionOptions,
    val schemaVersion: Int = 1
) {
    override fun toString() = "NodeSpec($type, v$schemaVersion)"
}

/** Only a fixed protocol discriminator may select the concrete deserialization target. */
internal object NodeSpecCodec {
    private val options = mapOf(
        NodeType.VLESS to ProtocolOptions.Vless::class.java,
        NodeType.VMESS to ProtocolOptions.Vmess::class.java,
        NodeType.TROJAN to ProtocolOptions.Trojan::class.java,
        NodeType.SHADOWSOCKS to ProtocolOptions.Shadowsocks::class.java,
        NodeType.ANYTLS to ProtocolOptions.AnyTls::class.java,
        NodeType.HYSTERIA to ProtocolOptions.Hysteria::class.java,
        NodeType.HYSTERIA2 to ProtocolOptions.Hysteria2::class.java,
        NodeType.TUIC to ProtocolOptions.Tuic::class.java,
        NodeType.WIREGUARD to ProtocolOptions.WireGuard::class.java,
        NodeType.SOCKS to ProtocolOptions.Socks::class.java,
        NodeType.HTTP to ProtocolOptions.Http::class.java,
        NodeType.NAIVE to ProtocolOptions.Naive::class.java,
        NodeType.MASQUE to ProtocolOptions.Masque::class.java
    )
    private val writer = Gson()
    private val readers = options.mapValues { (_, target) ->
        GsonBuilder().registerTypeAdapter(ProtocolOptions::class.java,
            JsonDeserializer<ProtocolOptions> { json, _, _ -> writer.fromJson(json, target) }
        ).create()
    }
    fun encode(spec: NodeSpec): String = writer.toJson(spec)
    fun decode(text: String): NodeSpec {
        val root = JsonParser.parseString(text).asJsonObject
        require(root.get("schemaVersion")?.asInt == 1) { "Unsupported NodeSpec schema" }
        val reader = readers.getValue(NodeType.valueOf(root.get("type").asString))
        return reader.fromJson(root, NodeSpec::class.java)
    }
}
