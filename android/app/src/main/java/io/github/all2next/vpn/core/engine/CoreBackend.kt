package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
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
    val outboundNodes: List<Node> = emptyList(),
    /** Dedicated local SOCKS inbounds used for one-shot node probes. */
    val failoverProbeEndpoints: Map<String, LocalSocksEndpoint> = emptyMap()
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

internal data class PreparedCore(val core: ProxyCore, val request: CoreRequest, val config: String,
    val previousFailures: List<String> = emptyList()
) {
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
    fun selectedOutboundTag(): String? = null
    /** Select an already loaded outbound without restarting the core or VPN tunnel. */
    fun selectOutboundTag(tag: String): Boolean = false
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

    private fun candidates(mode: CoreSelectionMode) =
        mode.core?.let { listOf(it) } ?: listOf(ProxyCore.SING_BOX, ProxyCore.XRAY)

    fun selectedCore(mode: CoreSelectionMode, node: Node): ProxyCore = resolve(mode, node).id

    fun resolve(mode: CoreSelectionMode, node: Node): CoreBackend {
        val failures = mutableListOf<String>()
        for (id in candidates(mode)) {
            val backend = entries[id]
            if (backend != null && backend.supports(node)) return backend
            failures += rejection(id, node)
        }
        throw CoreSelectionFailure(failures)
    }

    private fun rejection(core: ProxyCore, node: Node): String {
        val prefix = node.diagnosticId() + " " + node.type.protocol
        if (core !in entries) return "$prefix $core CORE_UNAVAILABLE"
        val reason = runCatching { CoreCompatibility.evaluate(node.spec, core).reason() }
            .getOrElse { core.displayName + " " + core.version + " INVALID_PARAMETER(nodeSpec)" }
        return "$prefix $reason，请检查节点参数或选择其他核心"
    }

    /** No started session exists at this point. Never retry startup, network or authentication errors. */
    suspend fun prepare(context: Context, mode: CoreSelectionMode, request: CoreRequest): PreparedCore {
        val failures = mutableListOf<String>()
        for (id in candidates(mode)) {
            currentCoroutineContext().ensureActive()
            val backend = entries[id]
            if (backend == null || !backend.supports(request.node)) {
                failures += rejection(id, request.node)
                continue
            }
            try {
                return prepareCandidates(context, backend, request).copy(previousFailures = failures.toList())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConfigFailure) {
                failures += request.node.diagnosticId() + " " + request.node.type.protocol + " " + failure.message
                android.util.Log.w("CoreRegistry", failures.last())
            }
        }
        throw CoreSelectionFailure(failures)
    }

    private suspend fun prepareCandidates(context: Context, backend: CoreBackend, request: CoreRequest): PreparedCore {
        if (request.outboundNodes.size <= 1) return backend.prepare(context, request)
        val accepted = mutableListOf(request.node)
        val primary = backend.prepare(context, request.copy(outboundNodes = listOf(request.node), failoverProbeEndpoints = emptyMap()))
        val preferences = requireNotNull(request.settings).protocolCoreSettings
        for (candidate in request.outboundNodes.distinctBy(Node::id)) {
            if (candidate.id == request.node.id) continue
            currentCoroutineContext().ensureActive()
            val mode = preferences.selectionModeFor(candidate.type)
            if (mode.core != null && mode.core != backend.id) continue
            if (!backend.supports(candidate)) {
                android.util.Log.w("CoreRegistry", "备用节点未载入 " + rejection(backend.id, candidate))
                continue
            }
            try {
                backend.prepare(context, CoreRequest(candidate, request.endpoint,
                    hysteriaUpMbps = request.hysteriaUpMbps, hysteriaDownMbps = request.hysteriaDownMbps))
                accepted += candidate
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                android.util.Log.w("CoreRegistry", "隔离备用节点 " + candidate.diagnosticId() + " " +
                    (if (error is ConfigFailure) error.message else error.javaClass.simpleName))
            }
        }
        fun subset(nodes: List<Node>): CoreRequest {
            val ids = nodes.map(Node::id).toSet()
            return request.copy(outboundNodes = nodes.toList(), failoverProbeEndpoints =
                if (ids.size == 1) emptyMap() else request.failoverProbeEndpoints.filterKeys(ids::contains))
        }
        if (accepted.size == 1) return primary
        try {
            return backend.prepare(context, subset(accepted))
        } catch (failure: ConfigFailure) {
            // Interactions between individually valid outbounds can still break the merged config.
            var best = primary
            for (candidate in accepted.drop(1)) {
                currentCoroutineContext().ensureActive()
                try {
                    best = backend.prepare(context, subset(best.request.outboundNodes + candidate))
                } catch (invalid: ConfigFailure) {
                    android.util.Log.w("CoreRegistry", "合并时隔离 " + candidate.diagnosticId() + " " + invalid.message)
                }
            }
            return best
        }
    }

    fun availableFor(type: NodeType): List<ProxyCore> = entries.values
        .filter { type in it.capabilities.protocols }.map { it.id }

    fun resolve(id: ProxyCore, node: Node): CoreBackend {
        val selected = backend(id)
        require(selected.supports(node)) { rejection(id, node) }
        return selected
    }
}

internal class CoreSelectionFailure(val failures: List<String>) : IllegalArgumentException(failures.joinToString("；"))

private fun Node.diagnosticId() = id.hashCode().toUInt().toString(16)
