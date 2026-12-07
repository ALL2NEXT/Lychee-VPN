package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint

import android.content.Context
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
    fun supports(node: Node): Boolean = node.type in capabilities.protocols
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

internal data class PreparedCore(val core: ProxyCore, val request: CoreRequest, val config: String) {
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

    fun selectedCore(mode: CoreSelectionMode, node: Node): ProxyCore = when (mode) {
        CoreSelectionMode.AUTO -> when {
            entries[ProxyCore.SING_BOX]?.supports(node) == true -> ProxyCore.SING_BOX
            entries[ProxyCore.XRAY]?.supports(node) == true -> ProxyCore.XRAY
            else -> {
                val available = entries[ProxyCore.SING_BOX]?.id
                    ?: entries[ProxyCore.XRAY]?.id
                    ?: error("没有可用的核心")
                resolve(available, node)
                available
            }
        }
        CoreSelectionMode.SING_BOX -> ProxyCore.SING_BOX
        CoreSelectionMode.XRAY -> ProxyCore.XRAY
    }

    fun resolve(mode: CoreSelectionMode, node: Node): CoreBackend =
        resolve(selectedCore(mode, node), node)

    fun availableFor(type: NodeType): List<ProxyCore> = entries.values
        .filter { type in it.capabilities.protocols }.map { it.id }

    fun resolve(id: ProxyCore, node: Node): CoreBackend {
        val selected = backend(id)
        val compatible = entries.values
            .filter { it.id != id && it.supports(node) }
            .map { it.id.displayName }
        val suggestion = compatible.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "；请改选 ")
            .orEmpty()
        require(node.type in selected.capabilities.protocols) {
            "${id.displayName} 不支持 ${node.type.protocol} 协议$suggestion"
        }
        require(selected.supports(node)) {
            "${id.displayName} 不支持该节点的扩展参数$suggestion"
        }
        return selected
    }
}
