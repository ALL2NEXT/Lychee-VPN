package io.github.all2next.vpn.modules.connection.application

import android.content.Context
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.diagnostics.EntryDetector
import android.util.Log
import io.github.all2next.vpn.core.engine.EnginePreferences
import io.github.all2next.vpn.core.platform.network.NetworkUtils
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.api.ConnectionFeedback
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.modules.connection.data.FailoverPreferences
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
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ConnectionController(
    private val context: Context,
    private val scope: CoroutineScope,
    nodes: NodeSelection,
    bandwidthDuration: StateFlow<Long>,
    bandwidthUrl: StateFlow<String>,
    ipAddressTestSettings: StateFlow<IpAddressTestSettings>,
    autoExitTest: () -> Boolean
) : ConnectionActions {
    private val tag = "ConnectionController"
    private val preferences = ConnectionPreferences(context)
    private val failover = FailoverPreferences(context)
    private val engine = EnginePreferences(context)
    override val cellularWarning = ServiceManager.cellularWarning
    private val lifecycle = ServiceManager.connection
    override val vpnState = lifecycle.vpnState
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

    private val entryRefresh = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    override fun refreshEntry() { entryRefresh.trySend(Unit) }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val entryDetection = nodes.currentNode.map { it?.server.orEmpty() }.distinctUntilChanged()
        .flatMapLatest { server ->
            entryRefresh.receiveAsFlow().map { server }.onStart { emit("") }
        }.transformLatest { server ->
        if (server.isBlank()) {
            emit(IpAddressSnapshot())
            return@transformLatest
        }
        val settings = ipAddressTestSettings.value
        emit(IpAddressSnapshot(IpAddressDetectionStatus.CHECKING))
        emit(EntryDetector.detect(server, settings) { host ->
            val network = BoxVpnService.activePhysicalNetwork() ?: NetworkUtils.physicalNetwork(context)
            checkNotNull(network).getAllByName(host)
        })
    }

    private val ipDetection = ConnectionIpDetection(context, scope, ipAddressTestSettings, autoExitTest)
    override val ipAddressDetectionState = ipDetection.state
    private val requests = ConnectionRequests(
        scope, lifecycle, nodes,
        networkAvailable = { NetworkUtils.physicalNetwork(context) != null },
        awaitOriginalIp = ipDetection::awaitBeforeConnection,
        proxyMode = { proxyMode.value },
        startVpn = { id, node, mode -> VpnCommands.startVpn(context, id, node, mode) }
    )
    override val feedback = lifecycle.feedback
    override val permissionRequest = requests.permissionRequest
    override val connectionRevision get() = lifecycle.revision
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

    suspend fun isNodeCoreConfigCompatible(node: Node): Boolean {
        return try {
            io.github.all2next.vpn.core.engine.CoreBackends.registry.prepare(
                context, protocolCoreSettings.value.selectionModeFor(node.type),
                io.github.all2next.vpn.core.engine.CoreRequest(node, 10808)
            )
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

            requests.restart(mode)
        }
    }
    override fun setVpnInboundMode(core: ProxyCore, mode: VpnInboundMode) {
        scope.launch {
            vpnInboundModeLock.withLock {
                if (vpnState.value != VpnState.CONNECTED && vpnState.value != VpnState.DISCONNECTED) {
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

    override fun connectDirect(node: Node) = requests.connect(node)
    override fun disconnect() = requests.disconnect()
    override fun cancelConnection() = requests.cancel()
    override fun retryConnection(feedback: ConnectionFeedback) = requests.retry(feedback)
    override fun dismissFeedback(feedback: ConnectionFeedback) = lifecycle.dismiss(feedback)
    override fun resolveVpnPermission(id: Long, problem: ConnectionProblem?) = requests.permissionResolved(id, problem)
    override fun refreshExit() = ipDetection.refreshExit()
    override fun refreshOriginalIp() = ipDetection.refreshBeforeConnection()

    override fun selectAndConnectNode(node: Node, group: NodeGroupKey) = requests.selectNode(node, group)

    override fun connectTestWinner(node: Node, expectedRevision: Long) =
        requests.connectTestWinner(node, expectedRevision)

    fun restartVpnIfNeeded(changedMode: ProxyMode? = null) {
        if (changedMode == null || changedMode == proxyMode.value) requests.restart(proxyMode.value)
    }

    override fun cancelHysteriaBandwidthAdaptation() = hysteriaBandwidthAdaptation.cancel()

    suspend fun applyPerAppRouting(changedMode: ProxyMode) {
        val mode = preferences.proxyMode.first()
        if (mode == changedMode) requests.restart(mode)
    }

    fun dispose() = ipDetection.dispose()
}
