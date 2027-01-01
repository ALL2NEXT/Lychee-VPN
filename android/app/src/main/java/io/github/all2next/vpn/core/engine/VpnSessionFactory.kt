package io.github.all2next.vpn.core.engine

import android.content.Context
import io.github.all2next.vpn.core.engine.tun.HevSocksTunAdapter
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.network.socks.SocksCredentials
import io.github.all2next.vpn.core.platform.vpn.AndroidVpnHost
import io.github.all2next.vpn.core.platform.vpn.TunProvider
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ProxyCore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Starts sing-box with either a native TUN inbound or the HEV adapter. */
internal class VpnSessionFactory(
    private val registry: CoreRegistry = CoreBackends.registry,
    private val dataPlane: TunAdapter = HevSocksTunAdapter()
) {
    suspend fun prepare(
        context: Context,
        pool: ConnectionPool,
        settings: VpnRuntimeSettings
    ): PreparedVpnSession = withContext(Dispatchers.IO) {
        val endpointReservation = PortReservation()
        val apiReservation = PortReservation()
        try {
            val endpoint = LocalSocksEndpoint(
                LocalSocksEndpoint.LOOPBACK,
                endpointReservation.port,
                SocksCredentials("vpn", UUID.randomUUID().toString().replace("-", ""))
            )
            val control = ClashEndpoint(apiReservation.port, UUID.randomUUID().toString())
            val request = CoreRequest(
                pool = pool,
                control = control,
                endpoint = endpoint,
                settings = settings
            )
            val prepared = registry.prepare(context, request)
            PreparedVpnSession(
                backend = registry.backend(),
                core = prepared,
                endpointReservation = endpointReservation,
                apiReservation = apiReservation
            )
        } catch (error: Throwable) {
            apiReservation.close()
            endpointReservation.close()
            throw error
        }
    }

    /** Validates a replacement config without allocating new TUN/SOCKS/control endpoints. */
    suspend fun prepareReload(
        context: Context,
        pool: ConnectionPool,
        settings: VpnRuntimeSettings,
        endpoint: LocalSocksEndpoint,
        control: ClashEndpoint
    ): PreparedVpnSession = withContext(Dispatchers.IO) {
        val request = CoreRequest(
            pool = pool,
            control = control,
            endpoint = endpoint,
            settings = settings
        )
        PreparedVpnSession(
            backend = registry.backend(),
            core = registry.prepare(context, request),
            endpointReservation = null,
            apiReservation = null
        )
    }

    suspend fun start(
        context: Context,
        scope: CoroutineScope,
        prepared: PreparedVpnSession,
        host: AndroidVpnHost,
        onFailure: (String) -> Unit
    ): RunningVpnSession {
        currentCoroutineContext().ensureActive()
        prepared.releasePortForBinding()
        val coreTun = prepared.core.coreTun
        if (coreTun != null) {
            host.openTun(coreTun)
        }
        val core = startCore(
            context, scope, prepared, host, coreTun != null, onFailure
        )
        val runningAdapter = if (coreTun == null) {
            try {
                dataPlane.start(context, host, prepared.endpoint, onFailure)
            } catch (error: Throwable) {
                runCatching { core.close() }.onFailure(error::addSuppressed)
                runCatching { host.closeTun() }.onFailure(error::addSuppressed)
                throw error
            }
        } else {
            null
        }
        return RunningVpnSession(
            initialCore = core,
            adapter = runningAdapter,
            control = prepared.control,
            onFatalClose = { host.close() }
        )
    }

    private suspend fun startCore(
        context: Context,
        scope: CoroutineScope,
        prepared: PreparedVpnSession,
        host: AndroidVpnHost,
        reuseTun: Boolean,
        onFailure: (String) -> Unit
    ): CoreSession {
        val tunProvider: TunProvider? = if (reuseTun) ExistingTunProvider(host) else null
        return prepared.backend.start(
            context = context,
            scope = scope,
            prepared = prepared.core,
            tunProvider = tunProvider,
            onFailure = onFailure
        )
    }

    internal suspend fun reload(
        context: Context,
        scope: CoroutineScope,
        current: RunningVpnSession,
        replacement: PreparedVpnSession,
        fallback: PreparedVpnSession,
        host: AndroidVpnHost,
        onFailure: (String) -> Unit
    ): RunningVpnSession {
        current.replaceCore(
            startReplacement = {
                startCore(
                    context, scope, replacement, host, reuseTun = current.coreTun,
                    onFailure = onFailure
                )
            },
            startFallback = {
                startCore(
                    context, scope, fallback, host, reuseTun = current.coreTun,
                    onFailure = onFailure
                )
            },
            onFinished = {
                replacement.close()
                fallback.close()
            }
        )
        return current
    }
}

internal class PreparedVpnSession(
    internal val backend: CoreBackend,
    internal val core: PreparedCore,
    private val endpointReservation: PortReservation?,
    private val apiReservation: PortReservation?
) : AutoCloseable {
    val endpoint: LocalSocksEndpoint get() = core.request.endpoint
    val control: ClashEndpoint get() = checkNotNull(core.request.control)

    internal fun releasePortForBinding() {
        endpointReservation?.close()
        apiReservation?.close()
    }

    override fun close() {
        endpointReservation?.close()
        apiReservation?.close()
    }
}

private class ExistingTunProvider(
    private val host: AndroidVpnHost
) : TunProvider {
    override fun openTun(spec: io.github.all2next.vpn.core.platform.vpn.TunnelSpec): Int = 0
    override fun tunDescriptor() = host.tunDescriptor()
    override fun closeTun() = Unit
}

internal class RunningVpnSession(
    initialCore: CoreSession,
    private val adapter: TunAdapterSession?,
    val control: ClashEndpoint,
    private val onFatalClose: () -> Unit
) : CoreSession {
    @Volatile private var activeCore: CoreSession = initialCore
    @Volatile private var closed = false
    @Volatile private var coreGeneration = 0L
    @Volatile private var officialBase: CoreTraffic? = null
    @Volatile private var trafficBase: CoreTraffic? = null
    @Volatile private var lanBase: CoreTraffic? = null
    internal val coreTun: Boolean get() = adapter == null
    val usable: Boolean get() = !closed && activeCore.core == ProxyCore.SING_BOX

    override val core: ProxyCore get() = ProxyCore.SING_BOX
    override val endpoint: LocalSocksEndpoint = initialCore.endpoint

    override fun officialTraffic(): CoreTraffic? =
        sumTraffic(officialBase, activeCore.officialTraffic())

    override fun traffic(): CoreTraffic? =
        if (adapter == null) {
            activeCore.traffic()
        } else {
            sumTraffic(adapter.traffic(), sumTraffic(trafficBase, activeCore.lanTraffic()))
        }

    override fun runtimeTraffic(): CoreTrafficSamples {
        val coreSamples = activeCore.runtimeTraffic()
        fun adjusted(sample: CoreTrafficSample?): CoreTrafficSample? =
            sample?.copy(counterGeneration = sample.counterGeneration + coreGeneration)
        return if (adapter == null) {
            CoreTrafficSamples(adjusted(coreSamples?.tun), adjusted(coreSamples?.lan))
        } else {
            CoreTrafficSamples(adapter.trafficSample(), adjusted(coreSamples?.lan))
        }
    }

    override fun lanTraffic(): CoreTraffic? =
        sumTraffic(lanBase, activeCore.lanTraffic())

    internal suspend fun replaceCore(
        startReplacement: suspend () -> CoreSession,
        startFallback: suspend () -> CoreSession,
        onFinished: () -> Unit
    ) {
        check(!closed) { "VPN 会话已关闭" }
        val previous = activeCore
        officialBase = sumTraffic(officialBase, previous.officialTraffic())
        trafficBase = sumTraffic(trafficBase, previous.lanTraffic())
        lanBase = sumTraffic(lanBase, previous.lanTraffic())
        try {
            previous.close()
        } catch (error: Throwable) {
            closed = true
            runCatching { adapter?.close() }.onFailure(error::addSuppressed)
            runCatching { onFatalClose() }.onFailure(error::addSuppressed)
            onFinished()
            throw error
        }
        try {
            activeCore = startReplacement()
            coreGeneration += 1
        } catch (error: Throwable) {
            runCatching {
                activeCore = startFallback()
                coreGeneration += 1
            }.onFailure { rollbackError ->
                error.addSuppressed(rollbackError)
                closed = true
                runCatching { adapter?.close() }
                runCatching { onFatalClose() }
            }
            throw error
        } finally {
            onFinished()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        adapter?.close()
        activeCore.close()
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
