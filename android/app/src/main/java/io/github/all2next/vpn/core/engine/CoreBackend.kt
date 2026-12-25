package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import android.content.Context
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.coreCandidates
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import io.github.all2next.vpn.core.platform.vpn.vpnTunnelSpec

internal const val CORE_TUN_INBOUND_TAG = "core-tun-in"

/** Control-plane contract. Packet buffers never cross this boundary. */
internal interface CoreBackend {
    val id: ProxyCore
    val capabilities: CoreCapabilities
    fun supports(node: Node): Boolean = node.type in capabilities.protocols &&
        runCatching { CoreCompatibility.evaluate(node.spec, id).supported }.getOrDefault(false)
    fun validate(context: Context, config: String)
    suspend fun prepare(context: Context, request: CoreRequest): PreparedCore
    suspend fun start(
        context: Context,
        scope: CoroutineScope,
        prepared: PreparedCore,
        tunProvider: TunProvider?,
        onFailure: (String) -> Unit
    ): CoreSession
}

internal enum class DnsHandling {
    /** The data plane forwards DNS packets unchanged and the proxy core answers them. */
    CORE
}

internal data class CoreCapabilities(
    val protocols: Set<NodeType>,
    /** The core must expose a local SOCKS5 inbound for the HEV data plane. */
    val socks5Inbound: Boolean = true,
    val dnsHandling: DnsHandling = DnsHandling.CORE
)

internal data class CoreRequest(
    val node: Node,
    val endpoint: LocalSocksEndpoint,
    val settings: VpnRuntimeSettings? = null,
    val hysteriaUpMbps: Int = settings?.hysteriaUpMbps ?: 0,
    val hysteriaDownMbps: Int = settings?.hysteriaDownMbps ?: 0,
) {
    constructor(
        node: Node,
        socksPort: Int,
        settings: VpnRuntimeSettings? = null,
        hysteriaUpMbps: Int = settings?.hysteriaUpMbps ?: 0,
        hysteriaDownMbps: Int = settings?.hysteriaDownMbps ?: 0
    ) : this(node, LocalSocksEndpoint.unauthenticated(socksPort), settings, hysteriaUpMbps, hysteriaDownMbps)

    val isVpn: Boolean get() = settings != null
    val socksPort: Int get() = endpoint.port
    fun inboundMode(core: ProxyCore): VpnInboundMode =
        settings?.vpnInboundSettings?.modeFor(core) ?: VpnInboundMode.HEV

    fun coreTun(core: ProxyCore) =
        settings?.takeIf { inboundMode(core).usesCoreTun }?.let { vpnTunnelSpec(it.ipFamilySettings) }
}

internal data class PreparedCore(val core: ProxyCore, val request: CoreRequest, val config: String) {
    override fun toString() = "PreparedCore($core)"
    val inboundMode = request.inboundMode(core)
    val coreTun = request.coreTun(core)
}

internal data class CoreTraffic(val upload: Long, val download: Long)

internal data class CoreTrafficSample(
    val total: CoreTraffic,
    val sampledAtMillis: Long?,
    val receivedAtMillis: Long,
    val counterGeneration: Long
)

/** TUN and LAN are disjoint. Their child processes can report at different times. */
internal data class CoreTrafficSamples(val tun: CoreTrafficSample?, val lan: CoreTrafficSample?)

internal fun sumTraffic(first: CoreTraffic?, second: CoreTraffic?): CoreTraffic? =
    if (first == null) second else if (second == null) first
    else CoreTraffic(first.upload + second.upload, first.download + second.download)

internal interface CoreSession : AutoCloseable {
    val core: ProxyCore
    val endpoint: LocalSocksEndpoint
    val socksPort: Int get() = endpoint.port
    fun traffic(): CoreTraffic? = null
    fun runtimeTraffic(): CoreTrafficSamples? = null
    /** Only LAN ingress; excludes the local SOCKS traffic already counted by HEV. */
    fun lanTraffic(): CoreTraffic? = null
    /** Idempotent; must release native resources before returning. */
    override fun close()
}

/** Registering a backend is the only dispatch point used by VPN and probes. */
internal class CoreRegistry(backends: List<CoreBackend>) {
    private val entries = backends.associateBy { it.id }

    init {
        backends.forEach { backend ->
            require(backend.capabilities.socks5Inbound) {
                "${backend.id.displayName} requires a SOCKS5 inbound for HEV"
            }
            require(backend.capabilities.dnsHandling == DnsHandling.CORE) {
                "${backend.id.displayName} must handle DNS forwarded by the data plane"
            }
        }
        require(entries.size == backends.size) { "重复注册内核" }
    }

    fun backend(id: ProxyCore): CoreBackend = entries[id]
        ?: error("${id.displayName} 内核尚未安装")

    fun resolve(node: Node): CoreBackend {
        node.type.coreCandidates.forEach { id ->
            entries[id]?.takeIf { it.supports(node) }?.let { return it }
        }
        throw CoreSelectionFailure(rejection(node))
    }

    /** 已安装且支持该节点的首选内核；均不支持时返回首选候选，仅用于界面展示。 */
    fun preferredCore(node: Node): ProxyCore =
        node.type.coreCandidates.firstOrNull { entries[it]?.supports(node) == true }
            ?: node.type.coreCandidates.first()

    private fun rejection(node: Node): String {
        val prefix = node.diagnosticId() + " " + node.type.protocol
        val reasons = node.type.coreCandidates.joinToString("; ") { core ->
            if (core !in entries) "$core CORE_UNAVAILABLE"
            else runCatching { CoreCompatibility.evaluate(node.spec, core).reason() }
                .getOrElse { core.displayName + " " + core.version + " INVALID_PARAMETER(nodeSpec)" }
        }
        return "$prefix $reasons，请检查节点参数"
    }

    suspend fun prepare(context: Context, request: CoreRequest): PreparedCore {
        currentCoroutineContext().ensureActive()
        val backend = resolve(request.node)
        return try {
            backend.prepare(context, request)
        } catch (failure: ConfigFailure) {
            throw CoreSelectionFailure(request.node.diagnosticId() + " " + request.node.type.protocol + " " + failure.message)
        }
    }
}

internal class CoreSelectionFailure(message: String) : IllegalArgumentException(message)

private fun Node.diagnosticId() = id.hashCode().toUInt().toString(16)
