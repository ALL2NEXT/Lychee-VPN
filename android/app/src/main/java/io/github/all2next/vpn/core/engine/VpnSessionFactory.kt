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
import io.github.all2next.vpn.shared.model.PolicyPool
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
        pool: PolicyPool,
        settings: VpnRuntimeSettings,
    ): PreparedVpnSession = withContext(Dispatchers.IO) {
        val reservation = PortReservation()
        var api: PortReservation? = null
        try {
            api = PortReservation()
            val endpoint = LocalSocksEndpoint(
                LocalSocksEndpoint.LOOPBACK,
                reservation.port,
                SocksCredentials("vpn", UUID.randomUUID().toString().replace("-", ""))
            )
            val request = CoreRequest(
                pool = pool,
                control = ClashEndpoint(api.port, UUID.randomUUID().toString()),
                endpoint = endpoint,
                settings = settings,
            )
            val prepared = registry.prepare(context, request)
            PreparedVpnSession(registry.backend(), prepared, reservation, api)
        } catch (error: Throwable) {
            api?.close()
            reservation.close()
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
    private val reservation: PortReservation,
    private val api: PortReservation
) : AutoCloseable {
    val endpoint: LocalSocksEndpoint get() = core.request.endpoint

    internal fun releasePortForBinding() = close()
    override fun close() {
        reservation.close()
        api.close()
    }
}

internal class PortReservation : AutoCloseable {
    private val closed = AtomicBoolean()
    private val socket = ServerSocket(0, 1, InetAddress.getByName(LocalSocksEndpoint.LOOPBACK))
    val port: Int get() = socket.localPort

    override fun close() {
        if (closed.compareAndSet(false, true)) socket.close()
    }
}
