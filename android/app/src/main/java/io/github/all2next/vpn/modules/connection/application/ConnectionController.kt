package io.github.all2next.vpn.modules.connection.application

import android.content.Context
import android.util.Log
import io.github.all2next.vpn.core.engine.EnginePreferences
import io.github.all2next.vpn.core.platform.network.NetworkUtils
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionState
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
    private val nodes: NodeSelection,
    bandwidthDuration: StateFlow<Long>,
    bandwidthUrl: StateFlow<String>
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

    override fun setProtocolCore(nodeType: NodeType, core: ProxyCore) {
        if (protocolCoreSettings.value.coreFor(nodeType) == core) return
        scope.launch {
            engine.setProtocolCore(nodeType, core)
            restartVpnIfNeeded()
        }
    }

    private suspend fun connectNode(node: Node) {
        nodes.saveSelectedNode(node.id)
        Log.i(tag, "Connecting directly to selected node: ${node.getDisplayName()}")
        when (vpnState.value) {
            VpnState.DISCONNECTED -> {
                if (!NetworkUtils.isNetworkAvailable(context)) {
                    Log.w(tag, "Direct VPN start requested while network is unavailable")
                }
                VpnCommands.startVpn(context, node, proxyMode.value)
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
            val backend = io.github.all2next.vpn.core.engine.CoreBackends.registry.resolve(protocolCoreSettings.value.coreFor(node.type), node)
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
                val node = nodes.currentNode.value ?: run {
                    Log.w(tag, "VPN start ignored: no selected node")
                    return
                }

                scope.launch {
                    if (!NetworkUtils.isNetworkAvailable(context)) {
                        Log.w(tag, "VPN start requested while network is unavailable")
                    }
                    Log.i(tag, "VPN start requested from UI")
                    VpnCommands.startVpn(context, node, proxyMode.value)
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

    override fun detectCurrentIpAddresses(settings: IpAddressTestSettings) {
        if (_ipAddressDetectionState.value.isChecking) return
        _ipAddressDetectionState.value = IpAddressDetectionState(isChecking = true)
        val normalizedSettings = settings.normalized()
        scope.launch {
            val lookup = PublicIpAddressDetector.detect(
                socksEndpoint = BoxVpnService.activeSocksEndpoint(),
                settings = normalizedSettings
            )
            _ipAddressDetectionState.value = IpAddressDetectionState(
                hasChecked = true,
                ipv4Results = lookup.ipv4Results,
                ipv6Results = lookup.ipv6Results
            )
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
            if (!NetworkUtils.isNetworkAvailable(context)) {
                Log.w(tag, "Default VPN start requested while network is unavailable")
            }
            VpnCommands.startVpn(context, node, proxyMode.value)
        }
    }

    override fun selectAndConnectNode(node: Node, group: NodeGroupKey) {
        nodes.selectNodeGroupAndThen(group) { connectNode(node) }
    }

    override fun connectTestWinner(node: Node) {
        VpnCommands.startVpn(context, node, proxyMode.value)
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
        scope.launch {
            ServiceManager.errorMessage.collect { message ->
                if (message != null) {
                    ServiceManager.clearError()
                }
            }
        }
    }
}
