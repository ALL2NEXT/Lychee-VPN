package io.github.all2next.vpn.modules.connection.application

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import io.github.all2next.vpn.core.engine.EnginePreferences
import io.github.all2next.vpn.core.platform.network.NetworkUtils
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.modules.connection.data.FailoverPreferences
import io.github.all2next.vpn.modules.connection.diagnostics.PublicIpAddressDetector
import io.github.all2next.vpn.modules.connection.session.BoxVpnService
import io.github.all2next.vpn.modules.connection.session.ServiceManager
import io.github.all2next.vpn.modules.connection.session.VpnCommands
import io.github.all2next.vpn.modules.node.api.NodeSelection
import io.github.all2next.vpn.shared.model.FailoverDetectionSettings
import io.github.all2next.vpn.shared.model.FailoverSettings
import io.github.all2next.vpn.shared.model.FailoverTransferStrategy
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.CoreSelectionMode
import io.github.all2next.vpn.shared.model.ProtocolCoreSettings
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnInboundSettings
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ConnectionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val nodes: NodeSelection,
    bandwidthDuration: StateFlow<Long>,
    bandwidthUrl: StateFlow<String>,
    private val ipAddressTestSettings: StateFlow<IpAddressTestSettings>
) : ConnectionActions {
    private val tag = "ConnectionController"
    private val preferences = ConnectionPreferences(context)
    private val failover = FailoverPreferences(context)
    private val engine = EnginePreferences(context)
    override val cellularWarning = ServiceManager.cellularWarning
    override val vpnState = ServiceManager.vpnState
    private val hysteriaBandwidthAdaptation = HysteriaBandwidthAdaptation(
        scope = scope,
        preferences = preferences,
        durationMs = { bandwidthDuration.value },
        downloadUrl = { bandwidthUrl.value }
    )
    override val isHysteriaBandwidthAdapting = hysteriaBandwidthAdaptation.isHysteriaBandwidthAdapting

    override val proxyMode = preferences.proxyMode.stateIn(
        scope,
        SharingStarted.Lazily,
        ProxyMode.SMART
    )

    private val vpnInboundModeLock = Mutex()
    override val vpnInboundSettings = engine.vpnInboundSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        VpnInboundSettings()
    )

    override val lanInboundSettings = preferences.lanInboundSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        LanInboundSettings()
    )

    override val failoverSettings = failover.failoverSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        FailoverSettings()
    )
    override val failoverRuntimeStatus = ServiceManager.failoverStatus

    private val _ipAddressDetectionState = MutableStateFlow(IpAddressDetectionState())
    override val ipAddressDetectionState = _ipAddressDetectionState.asStateFlow()
    private var beforeDetectionJob: Job? = null
    private var afterDetectionJob: Job? = null
    private var beforeGeneration = 0L
    private var afterGeneration = 0L
    private var networkRevision = 0L
    private var beforeDetectionRevision = -1L
    private var beforeDetectionSettings: IpAddressTestSettings? = null
    private var connectionStartPending = false
    private var defaultNetworkCallback: ConnectivityManager.NetworkCallback? = null

    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override val hysteriaBandwidthEnabled = preferences.hysteriaBandwidthEnabled.stateIn(scope, SharingStarted.Eagerly, AppConfig.HYSTERIA_BANDWIDTH_ENABLED)
    override val hysteriaUpMbps = preferences.hysteriaUpMbps.stateIn(scope, SharingStarted.Eagerly, AppConfig.HYSTERIA_UP_MBPS)
    override val hysteriaDownMbps = preferences.hysteriaDownMbps.stateIn(scope, SharingStarted.Eagerly, AppConfig.HYSTERIA_DOWN_MBPS)
    override val protocolCoreSettings = engine.protocolCoreSettings.stateIn(
        scope,
        SharingStarted.Eagerly,
        ProtocolCoreSettings()
    )

    override fun setHysteriaUpMbps(value: Int) {
        scope.launch {
            preferences.setHysteriaUpMbps(value)
        }
    }

    override fun setHysteriaBandwidthEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setHysteriaBandwidthEnabled(enabled)
        }
    }

    override fun setHysteriaDownMbps(value: Int) {
        scope.launch {
            preferences.setHysteriaDownMbps(value)
        }
    }

    override fun adaptHysteriaBandwidth() = hysteriaBandwidthAdaptation.start()

    override fun setProtocolCore(nodeType: NodeType, mode: CoreSelectionMode) {
        if (protocolCoreSettings.value.selectionModeFor(nodeType) == mode) return
        scope.launch {
            engine.setProtocolCore(nodeType, mode)
            restartVpnIfNeeded()
        }
    }

    private suspend fun connectNode(node: Node) {
        nodes.saveSelectedNode(node.id)
        Log.i(tag, "Connecting directly to selected node: ${node.getDisplayName()}")
        when (vpnState.value) {
            VpnState.DISCONNECTED -> {
                startVpnAfterIpCheck(node, proxyMode.value)
            }
            VpnState.CONNECTED -> VpnCommands.startVpn(
                context,
                node,
                proxyMode.value
            )
            else -> Log.i(tag, "Direct node connection ignored while VPN is transitioning")
        }
    }

    suspend fun isNodeCoreConfigCompatible(node: Node): Boolean {
        return try {
            val backend = io.github.all2next.vpn.core.engine.CoreBackends.registry.resolve(
                protocolCoreSettings.value.selectionModeFor(node.type), node
            )
            backend.prepare(context, io.github.all2next.vpn.core.engine.CoreRequest(node, 10808))
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(tag, "Imported node is incompatible: " + node.type + "/" + error.javaClass.simpleName)
            false
        }
    }

    override fun setProxyMode(mode: ProxyMode) {
        scope.launch {
            preferences.setProxyMode(mode)

            // If VPN is connected, restart to apply new mode config
            if (vpnState.value == VpnState.CONNECTED) {
                nodes.currentNode.value?.let { node ->
                    // Notify user (Optional, usually ConnectButton shows 'Connecting...')
                    Log.i(tag, "Restarting VPN to apply Proxy Mode: $mode")
                    VpnCommands.startVpn(context, node, mode)
                }
            }
        }
    }

    override fun setVpnInboundMode(core: ProxyCore, mode: VpnInboundMode) {
        scope.launch {
            vpnInboundModeLock.withLock {
                if (vpnState.value == VpnState.CONNECTING || vpnState.value == VpnState.DISCONNECTING) {
                    return@withLock
                }
                if (engine.vpnInboundSettings.first().modeFor(core) == mode) return@withLock
                engine.setVpnInboundMode(core, mode)
                if (BoxVpnService.currentCore == core) restartVpnIfNeeded()
            }
        }
    }

    override fun setLanInboundEnabled(enabled: Boolean) {
        scope.launch {
            preferences.setLanInboundEnabled(enabled)
            // 局域网入站由 VPN 核心配置创建，运行中修改后需要重启核心。
            restartVpnIfNeeded()
        }
    }

    override fun setLanInboundDetails(port: Int, username: String, password: String) {
        scope.launch {
            preferences.setLanInboundDetails(port, username, password)
            // 端口和认证信息属于核心启动配置，保存后立即应用到运行中的 VPN。
            restartVpnIfNeeded()
        }
    }

    override fun setFailoverDetection(settings: FailoverDetectionSettings) {
        scope.launch { failover.setFailoverDetection(settings) }
    }

    override fun setFailoverDetectionEnabled(enabled: Boolean) {
        scope.launch { failover.setFailoverDetectionEnabled(enabled) }
    }

    override fun setFailoverTransferStrategy(strategy: FailoverTransferStrategy?) {
        scope.launch { failover.setFailoverTransferStrategy(strategy) }
    }

    override fun setLanInboundProxyMode(mode: ProxyMode) {
        scope.launch {
            val current = preferences.lanInboundSettings.first()
            if (current.proxyMode == mode) return@launch
            preferences.setLanInboundProxyMode(mode)
            if (current.enabled) restartVpnIfNeeded()
        }
    }

    override fun clearCellularWarning() = ServiceManager.clearCellularWarning()

    override fun toggleVpn() {
        when (vpnState.value) {
            VpnState.DISCONNECTED -> {
                if (connectionStartPending) return
                val node = nodes.currentNode.value ?: run {
                    Log.w(tag, "VPN start ignored: no selected node")
                    return
                }

                scope.launch {
                    connectionStartPending = true
                    try {
                        ensureBeforeSnapshot()
                        if (vpnState.value != VpnState.DISCONNECTED) return@launch
                    if (!NetworkUtils.isNetworkAvailable(context)) {
                        Log.w(tag, "VPN start requested while network is unavailable")
                    }
                    Log.i(tag, "VPN start requested from UI")
                    VpnCommands.startVpn(context, node, proxyMode.value)
                    } finally {
                        connectionStartPending = false
                    }
                }
            }
            VpnState.CONNECTED -> {
                Log.i(tag, "VPN stop requested from UI")
                VpnCommands.stopVpn(context)
            }
            else -> {
                // 正在连接或断开中，忽略
            }
        }
    }

    /**
     * 重启 VPN 如果正在运行 (用于应用设置变更)
     */
    fun restartVpnIfNeeded(changedMode: ProxyMode? = null) {
        // 修改未运行的另一模式时不重启当前 VPN。
        if (changedMode != null && proxyMode.value != changedMode) return
        if (vpnState.value == VpnState.CONNECTED) {
            nodes.currentNode.value?.let { node ->
                Log.i(tag, "Settings changed, restarting VPN to apply...")
                Log.i(tag, "Restarting VPN after settings change")
                VpnCommands.startVpn(context, node, proxyMode.value)
            }
        }
    }

    override fun startSelectedOrFirstConnection() {
        scope.launch {
            val node = nodes.selectedNodeForConnection() ?: return@launch

            nodes.saveSelectedNode(node.id)
            Log.i(
                tag,
                "Connecting to selected/default node: ${node.getDisplayName()}"
            )
            startVpnAfterIpCheck(node, proxyMode.value)
        }
    }

    override fun selectAndConnectNode(node: Node, group: NodeGroupKey) {
        nodes.selectNodeGroupAndThen(group) { connectNode(node) }
    }

    override fun connectTestWinner(node: Node) {
        scope.launch { startVpnAfterIpCheck(node, proxyMode.value) }
    }

    override fun cancelHysteriaBandwidthAdaptation() = hysteriaBandwidthAdaptation.cancel()

    suspend fun applyPerAppRouting(changedMode: ProxyMode) {
        if (vpnState.value != VpnState.CONNECTED) return
        val liveNode = ServiceManager.currentNode.value ?: return
        val mode = preferences.proxyMode.first()
        if (mode != changedMode) return
        VpnCommands.startVpn(context, liveNode, mode)
    }

    init {
        observeVpnStateForIpDetection()
        observeNetworkChangesForIpDetection()
        observeIpAddressSettings()
        scope.launch {
            ServiceManager.errorMessage.collect { message ->
                if (message != null) {
                    ServiceManager.clearError()
                }
            }
        }
    }

    private suspend fun startVpnAfterIpCheck(node: Node, mode: ProxyMode) {
        if (vpnState.value == VpnState.DISCONNECTED) ensureBeforeSnapshot()
        if (vpnState.value != VpnState.DISCONNECTED) return
        if (!NetworkUtils.isNetworkAvailable(context)) {
            Log.w(tag, "VPN start requested while network is unavailable")
        }
        VpnCommands.startVpn(context, node, mode)
    }

    private suspend fun ensureBeforeSnapshot() {
        val settings = ipAddressTestSettings.value.normalized()
        val current = _ipAddressDetectionState.value.before
        val hasEnabledAddress = (settings.ipv4Enabled && current.ipv4Results.any { it.address != null }) ||
            (settings.ipv6Enabled && current.ipv6Results.any { it.address != null })
        if (
            current.status == IpAddressDetectionStatus.COMPLETE && hasEnabledAddress &&
            beforeDetectionRevision == networkRevision && beforeDetectionSettings == settings
        ) return

        val job = if (
            current.status == IpAddressDetectionStatus.CHECKING &&
            beforeDetectionRevision == networkRevision && beforeDetectionSettings == settings
        ) {
            beforeDetectionJob ?: startBeforeDetection(force = true, settings = settings)
        } else {
            startBeforeDetection(force = true, settings = settings)
        }
        val waitMillis = minOf(settings.timeoutSeconds * 1_000L, PRECONNECT_IP_WAIT_MS)
        withTimeoutOrNull(waitMillis) { job.join() }
        if (job.isActive) {
            beforeGeneration++
            job.cancel()
            _ipAddressDetectionState.update { state ->
                state.copy(before = state.before.copy(status = IpAddressDetectionStatus.TIMED_OUT))
            }
        }
    }

    private fun startBeforeDetection(
        force: Boolean,
        settings: IpAddressTestSettings = ipAddressTestSettings.value.normalized()
    ): Job {
        val state = _ipAddressDetectionState.value.before
        if (!force && state.status == IpAddressDetectionStatus.CHECKING) {
            return beforeDetectionJob?.takeIf { it.isActive } ?: scope.launch { }
        }
        if (!force && state.status == IpAddressDetectionStatus.COMPLETE &&
            beforeDetectionRevision == networkRevision && beforeDetectionSettings == settings
        ) return beforeDetectionJob?.takeIf { it.isActive } ?: scope.launch { }

        beforeDetectionJob?.cancel()
        val generation = ++beforeGeneration
        val revision = networkRevision
        beforeDetectionRevision = revision
        beforeDetectionSettings = settings
        _ipAddressDetectionState.update { current ->
            current.copy(before = IpAddressSnapshot(status = IpAddressDetectionStatus.CHECKING))
        }
        return scope.launch {
            try {
                val lookup = PublicIpAddressDetector.detect(socksEndpoint = null, settings = settings)
                if (generation != beforeGeneration || revision != networkRevision) return@launch
                val hasAddress = lookup.ipv4Results.any { it.address != null } ||
                    lookup.ipv6Results.any { it.address != null }
                _ipAddressDetectionState.update { current ->
                    current.copy(
                        before = IpAddressSnapshot(
                            status = if (hasAddress) IpAddressDetectionStatus.COMPLETE
                            else IpAddressDetectionStatus.FAILED,
                            ipv4Results = lookup.ipv4Results,
                            ipv6Results = lookup.ipv6Results
                        )
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == beforeGeneration && revision == networkRevision) {
                    Log.w(tag, "Direct public IP detection failed", error)
                    _ipAddressDetectionState.update { current ->
                        current.copy(before = IpAddressSnapshot(status = IpAddressDetectionStatus.FAILED))
                    }
                }
            }
        }.also { beforeDetectionJob = it }
    }

    private fun startAfterDetection() {
        afterDetectionJob?.cancel()
        val generation = ++afterGeneration
        val revision = networkRevision
        val settings = ipAddressTestSettings.value.normalized()
        _ipAddressDetectionState.update { current ->
            current.copy(after = IpAddressSnapshot(status = IpAddressDetectionStatus.CHECKING))
        }
        afterDetectionJob = scope.launch {
            try {
                // SOCKS 端点不可用时将连接后查询标记为失败，不回退到直连网络。
                val endpoint = BoxVpnService.activeSocksEndpoint()
                val lookup = if (endpoint == null) null else {
                    PublicIpAddressDetector.detect(socksEndpoint = endpoint, settings = settings)
                }
                if (
                    generation != afterGeneration || revision != networkRevision ||
                    vpnState.value != VpnState.CONNECTED
                ) return@launch
                val hasAddress = lookup?.let {
                    it.ipv4Results.any { result -> result.address != null } ||
                        it.ipv6Results.any { result -> result.address != null }
                } == true
                _ipAddressDetectionState.update { current ->
                    current.copy(
                        after = IpAddressSnapshot(
                            status = if (hasAddress) IpAddressDetectionStatus.COMPLETE
                            else IpAddressDetectionStatus.FAILED,
                            ipv4Results = lookup?.ipv4Results.orEmpty(),
                            ipv6Results = lookup?.ipv6Results.orEmpty()
                        )
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == afterGeneration && revision == networkRevision) {
                    Log.w(tag, "VPN public IP detection failed", error)
                    _ipAddressDetectionState.update { current ->
                        current.copy(after = IpAddressSnapshot(status = IpAddressDetectionStatus.FAILED))
                    }
                }
            }
        }
    }

    private fun observeVpnStateForIpDetection() {
        scope.launch {
            var previous: VpnState? = null
            vpnState.collect { state ->
                when (state) {
                    VpnState.CONNECTED -> startAfterDetection()
                    VpnState.CONNECTING, VpnState.DISCONNECTING -> clearAfterDetection()
                    VpnState.DISCONNECTED -> {
                        clearAfterDetection()
                        val wasConnected = previous == VpnState.CONNECTED || previous == VpnState.DISCONNECTING
                        if (wasConnected) {
                            beforeDetectionJob?.cancel()
                            _ipAddressDetectionState.update { it.copy(before = IpAddressSnapshot()) }
                        }
                        startBeforeDetection(force = wasConnected)
                    }
                }
                previous = state
            }
        }
    }

    private fun observeIpAddressSettings() {
        scope.launch {
            ipAddressTestSettings
                .map { it.normalized() }
                .distinctUntilChanged()
                .drop(1)
                .collect { settings ->
                    beforeDetectionJob?.cancel()
                    beforeGeneration++
                    afterDetectionJob?.cancel()
                    afterGeneration++
                    when (vpnState.value) {
                        VpnState.DISCONNECTED -> {
                            _ipAddressDetectionState.value = IpAddressDetectionState()
                            startBeforeDetection(force = true, settings = settings)
                        }
                        VpnState.CONNECTED -> {
                            _ipAddressDetectionState.update { it.copy(after = IpAddressSnapshot()) }
                            startAfterDetection()
                        }
                        VpnState.CONNECTING, VpnState.DISCONNECTING -> {
                            _ipAddressDetectionState.update { it.copy(after = IpAddressSnapshot()) }
                        }
                    }
                }
        }
    }

    private fun clearAfterDetection() {
        afterGeneration++
        afterDetectionJob?.cancel()
        afterDetectionJob = null
        if (_ipAddressDetectionState.value.after != IpAddressSnapshot()) {
            _ipAddressDetectionState.update { it.copy(after = IpAddressSnapshot()) }
        }
    }

    private fun observeNetworkChangesForIpDetection() {
        scope.launch {
            var observedRevision = 0L
            ServiceManager.networkRevision.collect { revision ->
                if (revision > observedRevision) {
                    observedRevision = revision
                    invalidateIpAddressesForNetworkChange()
                }
            }
        }
        var previousNetwork = connectivity.activeNetwork
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    if (network == previousNetwork) return@launch
                    previousNetwork = network
                    val capabilities = connectivity.getNetworkCapabilities(network)
                    if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
                        invalidateIpAddressesForNetworkChange()
                    }
                }
            }

            override fun onLost(network: Network) {
                scope.launch {
                    if (network != previousNetwork) return@launch
                    previousNetwork = null
                    invalidateIpAddressesForNetworkChange()
                }
            }
        }
        defaultNetworkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure { Log.w(tag, "Could not observe default network changes", it) }
    }

    fun dispose() {
        defaultNetworkCallback?.let { callback ->
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
        defaultNetworkCallback = null
        beforeDetectionJob?.cancel()
        afterDetectionJob?.cancel()
    }

    private fun invalidateIpAddressesForNetworkChange() {
        networkRevision++
        beforeDetectionJob?.cancel()
        beforeGeneration++
        afterDetectionJob?.cancel()
        afterGeneration++
        _ipAddressDetectionState.value = IpAddressDetectionState()
        when (vpnState.value) {
            VpnState.DISCONNECTED -> startBeforeDetection(force = true)
            VpnState.CONNECTED -> startAfterDetection()
            VpnState.CONNECTING, VpnState.DISCONNECTING -> Unit
        }
    }

    private companion object {
        const val PRECONNECT_IP_WAIT_MS = 2_000L
    }
}
