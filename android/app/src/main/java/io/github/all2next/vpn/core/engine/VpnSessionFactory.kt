package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.SocksCredentials

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.core.engine.tun.HevSocksTunAdapter
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.core.engine.VpnRuntimeSettings
import io.github.all2next.vpn.core.platform.vpn.AndroidVpnHost
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Starts the selected core with either a native TUN inbound or the HEV adapter. */
internal class VpnSessionFactory(
    private val registry: CoreRegistry = CoreBackends.registry,
    private val dataPlane: TunAdapter = HevSocksTunAdapter()
) {
    suspend fun prepare(
        context: Context,
        node: Node,
        settings: VpnRuntimeSettings,
        failoverNodes: List<Node> = emptyList()
    ): PreparedVpnSession = withContext(Dispatchers.IO) {
        val backend = registry.resolve(settings.protocolCoreSettings.selectionModeFor(node.type), node)
        val outboundNodes = (listOf(node) + failoverNodes)
            .distinctBy(Node::id)
            .filter { candidate ->
                runCatching {
                    registry.resolve(settings.protocolCoreSettings.selectionModeFor(candidate.type), candidate)
                        .id == backend.id
                }.getOrDefault(false)
            }
        val reservations = mutableListOf(PortReservation())
        try {
            val endpoint = LocalSocksEndpoint(
                LocalSocksEndpoint.LOOPBACK,
                reservations.first().port,
                SocksCredentials("vpn", UUID.randomUUID().toString().replace("-", ""))
            )
            val failoverProbeEndpoints = if (outboundNodes.size > 1) {
                outboundNodes.associate { candidate ->
                    val reservation = PortReservation().also(reservations::add)
                    candidate.id to LocalSocksEndpoint(LocalSocksEndpoint.LOOPBACK, reservation.port)
                }
            } else {
                emptyMap()
            }
            val request = CoreRequest(
                node = node,
                endpoint = endpoint,
                settings = settings,
                outboundNodes = outboundNodes,
                failoverProbeEndpoints = failoverProbeEndpoints
            )
            PreparedVpnSession(backend, backend.prepare(context, request), reservations, outboundNodes)
        } catch (error: Throwable) {
            reservations.forEach(PortReservation::close)
            throw error
        }
    }

    suspend fun start(
        context: Context,
        scope: CoroutineScope,
        prepared: PreparedVpnSession,
        host: AndroidVpnHost,
        onFailure: (String) -> Unit
    ): CoreSession {
        currentCoroutineContext().ensureActive()
        prepared.releasePortForBinding()
        val coreTun = prepared.core.coreTun != null
        val core = prepared.backend.start(context, scope, prepared.core, host.takeIf { coreTun }, onFailure)
        if (coreTun) return core
        return try {
            currentCoroutineContext().ensureActive()
            val adapter = dataPlane.start(
                context,
                host,
                prepared.endpoint,
                prepared.core.request.settings!!.ipFamilySettings,
                onFailure
            )
            combineCoreSession(core, adapter)
        } catch (error: Throwable) {
            runCatching { core.close() }.onFailure(error::addSuppressed)
            throw error
        }
    }
}

internal class PreparedVpnSession(
    internal val backend: CoreBackend,
    internal val core: PreparedCore,
    private val reservations: List<PortReservation>,
    val outboundNodes: List<Node>
) : AutoCloseable {
    val selectedCore: ProxyCore get() = backend.id
    val endpoint: LocalSocksEndpoint get() = core.request.endpoint

    internal fun releasePortForBinding() = reservations.forEach(PortReservation::close)
    override fun close() = reservations.forEach(PortReservation::close)
}

internal class PortReservation : AutoCloseable {
    private val closed = AtomicBoolean()
    private val socket = ServerSocket(0, 1, InetAddress.getByName(LocalSocksEndpoint.LOOPBACK))
    val port: Int get() = socket.localPort

    override fun close() {
        if (closed.compareAndSet(false, true)) socket.close()
    }
}
