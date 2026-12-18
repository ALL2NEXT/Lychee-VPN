package io.github.all2next.vpn.modules.connection.application

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.connection.diagnostics.PublicIpAddressDetector
import io.github.all2next.vpn.modules.connection.diagnostics.PublicIpAddressLookup
import io.github.all2next.vpn.modules.connection.session.BoxVpnService
import io.github.all2next.vpn.modules.connection.session.ServiceManager
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class ConnectionIpDetection(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: StateFlow<IpAddressTestSettings>,
    private val autoExitTest: () -> Boolean
) {
    private data class PhysicalLink(val network: Network, val properties: LinkProperties?, val validated: Boolean)

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val connection = ServiceManager.connection
    private val before = OriginalIpDetection(scope, ::isCurrentLink) { link, config ->
        withContext(Dispatchers.IO) {
            PublicIpAddressDetector.detect(settings = config, network = link.network).toSnapshot()
        }
    }
    private val after = MutableStateFlow(IpAddressSnapshot())
    val state = combine(before.snapshot, after, ::IpAddressDetectionState)
        .stateIn(scope, SharingStarted.Eagerly, IpAddressDetectionState())
    private var afterJob: Job? = null

    private val defaultCallback = networkCallback()
    private val physicalCallback = networkCallback()

    init {
        observeNetwork { connectivity.registerDefaultNetworkCallback(defaultCallback) }
        val physicalNetworks = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        observeNetwork { connectivity.registerNetworkCallback(physicalNetworks, physicalCallback) }
        scope.launch {
            combine(
                connection.vpnState,
                connection.currentNode.map { it?.id }.distinctUntilChanged(),
                settings.map { it.normalized() }.distinctUntilChanged(),
                ServiceManager.networkRevision
            ) { state, _, _, _ -> state }.collect { state ->
                refreshBeforeConnection()
                if (state != VpnState.CONNECTED || settings.value.enabledProbeSources.isEmpty()) {
                    afterJob?.cancel()
                    after.value = IpAddressSnapshot()
                }
            }
        }
    }

    fun refreshExit() {
        if (connection.vpnState.value == VpnState.CONNECTED) {
            if (afterJob?.isActive != true) startAfterDetection()
        } else if (canProbeDirectly()) {
            if (before.snapshot.value.status != IpAddressDetectionStatus.CHECKING) before.clear()
            refreshBeforeConnection(manual = true)
        }
    }

    fun refreshBeforeConnection(manual: Boolean = false) {
        val config = settings.value.normalized()
        before.invalidateIfChanged(config)
        if (!manual || config.enabledProbeSources.isEmpty()) return
        val link = physicalLink(connectivity.activeNetwork) ?: return
        if (canProbeDirectly()) before.refresh(link, config)
    }

    suspend fun awaitBeforeConnection() {
        if (!autoExitTest() || settings.value.enabledProbeSources.isEmpty()) return
        val link = physicalLink(connectivity.activeNetwork) ?: return
        if (canProbeDirectly()) before.await(link, settings.value.normalized())
    }

    private fun canProbeDirectly(): Boolean = !BoxVpnService.isRunning &&
        (connection.vpnState.value == VpnState.DISCONNECTED || connection.vpnState.value == VpnState.PREPARING)

    private fun physicalLink(network: Network?): PhysicalLink? {
        network ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        ) return null
        return PhysicalLink(
            network, connectivity.getLinkProperties(network),
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        )
    }

    private fun isCurrentLink(link: PhysicalLink): Boolean {
        physicalLink(connectivity.activeNetwork)?.let { return it == link }
        if (canProbeDirectly()) return false
        val underlay = BoxVpnService.activePhysicalNetwork()
        return (underlay == null || underlay == link.network) && physicalLink(link.network) == link
    }

    private fun startAfterDetection() {
        afterJob?.cancel()
        if (settings.value.enabledProbeSources.isEmpty()) {
            after.value = IpAddressSnapshot()
            return
        }
        val endpoint = BoxVpnService.activeSocksEndpoint()
        if (endpoint == null) {
            after.value = IpAddressSnapshot(status = IpAddressDetectionStatus.FAILED)
            return
        }
        val config = settings.value.normalized()
        after.value = IpAddressSnapshot(status = IpAddressDetectionStatus.CHECKING)
        afterJob = scope.launch {
            try {
                val result = PublicIpAddressDetector.detect(socksEndpoint = endpoint, settings = config)
                ensureActive()
                if (connection.vpnState.value == VpnState.CONNECTED && BoxVpnService.activeSocksEndpoint() == endpoint) {
                    after.value = result.toSnapshot()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                Log.w(TAG, "VPN IP lookup failed (${error.javaClass.simpleName})")
                after.value = IpAddressSnapshot(status = IpAddressDetectionStatus.FAILED)
            }
        }
    }

    private fun networkCallback() = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = changed()
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = changed()
        override fun onLost(network: Network) = changed()

        private fun changed() {
            scope.launch { refreshBeforeConnection() }
        }
    }

    private inline fun observeNetwork(register: () -> Unit) {
        try {
            register()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Network observation unavailable (${error.javaClass.simpleName})")
        }
    }

    fun dispose() {
        runCatching { connectivity.unregisterNetworkCallback(defaultCallback) }
        runCatching { connectivity.unregisterNetworkCallback(physicalCallback) }
        before.clear()
        afterJob?.cancel()
    }

    private fun PublicIpAddressLookup.toSnapshot(): IpAddressSnapshot {
        val hasAddress = ipv4Results.any { it.address != null } || ipv6Results.any { it.address != null }
        val status = when {
            hasAddress -> IpAddressDetectionStatus.COMPLETE
            timedOut -> IpAddressDetectionStatus.TIMED_OUT
            else -> IpAddressDetectionStatus.FAILED
        }
        return IpAddressSnapshot(status, ipv4Results, ipv6Results)
    }

    private companion object {
        const val TAG = "ConnectionIpDetection"
    }
}

/** The connection waits on the same lookup as the display, within an independent 300 ms budget. */
internal class OriginalIpDetection<K : Any>(
    private val scope: CoroutineScope,
    private val isCurrent: (K) -> Boolean,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val detect: suspend (K, IpAddressTestSettings) -> IpAddressSnapshot
) {
    private val _snapshot = MutableStateFlow(IpAddressSnapshot())
    val snapshot = _snapshot.asStateFlow()
    private var key: Pair<K, IpAddressTestSettings>? = null
    private var job: Job? = null
    private var completedAt = 0L

    // 展示和元数据设置改变时，复用已有的公网地址。
    private fun IpAddressTestSettings.probeKey() = copy(
        ipWhoIsEnabled = true, preferIpv6 = false
    )

    fun invalidateIfChanged(settings: IpAddressTestSettings) {
        val (network, config) = key ?: return
        if (settings.probeKey() != config || !isCurrent(network)) clear()
    }

    fun refresh(network: K, settings: IpAddressTestSettings, retryFailed: Boolean = false): Job? {
        val requested = network to settings.probeKey()
        if (key == requested) {
            job?.takeIf(Job::isActive)?.let { return it }
            val complete = snapshot.value.status == IpAddressDetectionStatus.COMPLETE
            if (complete && nowMs() - completedAt < CACHE_TTL_MS) return null
            if (!complete && !retryFailed) return null
        }
        clear()
        key = requested
        _snapshot.value = IpAddressSnapshot(status = IpAddressDetectionStatus.CHECKING)
        val lookup = scope.launch(start = CoroutineStart.LAZY) {
            val result = try {
                detect(network, settings)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("OriginalIpDetection", "Direct IP lookup failed (${error.javaClass.simpleName})")
                IpAddressSnapshot(status = IpAddressDetectionStatus.FAILED)
            }
            ensureActive()
            if (key == requested) {
                if (isCurrent(network)) {
                    completedAt = nowMs()
                    _snapshot.value = result
                } else {
                    clear()
                }
            }
        }
        job = lookup
        lookup.start()
        return lookup
    }

    suspend fun await(network: K, settings: IpAddressTestSettings) {
        // The lookup is already bound to the physical link and may finish for the display later.
        withTimeoutOrNull(PRECONNECT_WAIT_MS) { refresh(network, settings, retryFailed = true)?.join() }
    }

    fun clear() {
        key = null
        job?.cancel()
        job = null
        _snapshot.value = IpAddressSnapshot()
    }

    private companion object {
        const val PRECONNECT_WAIT_MS = 300L
        const val CACHE_TTL_MS = 5 * 60_000L
    }
}
