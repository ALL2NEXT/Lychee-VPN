package io.github.all2next.vpn.modules.connection.session

import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import io.github.all2next.vpn.core.engine.*
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.platform.vpn.AndroidVpnHost
import io.github.all2next.vpn.modules.connection.failover.VpnFailoverMonitor
import io.github.all2next.vpn.modules.connection.failover.resolveFailoverCandidates
import io.github.all2next.vpn.modules.connection.notification.VpnNotificationFactory
import io.github.all2next.vpn.modules.connection.traffic.LocalTrafficUsageStore
import io.github.all2next.vpn.modules.account.api.readAccountIdentity
import io.github.all2next.vpn.shared.model.BackendSessionRef
import io.github.all2next.vpn.modules.connection.traffic.TrafficReporter
import io.github.all2next.vpn.core.platform.security.NativeSecurityDetector
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.modules.connection.api.VpnNotificationDestination
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.modules.connection.data.FailoverPreferences
import io.github.all2next.vpn.modules.node.api.persistedConnectionNodes
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.ProxyMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Android foreground host; native details live behind CoreBackend. */
class BoxVpnService : VpnService() {
    companion object {
        private const val TAG = "BoxVpnService"
        private const val TRAFFIC_REPORT_INTERVAL_MS = 30L * 60L * 1000L
        private val operations = Mutex()
        @Volatile private var owner: BoxVpnService? = null
        @Volatile var isRunning = false
            private set
        @Volatile var currentNodeName: String? = null
            private set
        @Volatile var currentNodeGroupName: String? = null
            private set
        @Volatile var currentCore: ProxyCore? = null
            private set
        @Volatile var uploadTotal = 0L
            private set
        @Volatile var downloadTotal = 0L
            private set
        @Volatile private var internalSocksEndpoint: LocalSocksEndpoint? = null

        /** 当前 VPN 的应用内探测出口；仅在核心和 TUN 均已就绪时返回。 */
        internal fun activeSocksEndpoint(): LocalSocksEndpoint? =
            internalSocksEndpoint?.takeIf { isRunning }

        /** Resolve node entrances on the underlay, avoiding the VPN's fake-IP DNS. */
        internal fun activePhysicalNetwork(): android.net.Network? =
            owner?.host?.currentNetwork?.takeIf { isRunning }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val controller = CoreSessionController()
    private val runtimeOwner = Any()
    private val failoverMonitor = VpnFailoverMonitor(this, controller, { activeNode }, ::updateActiveFailoverNode)
    private val sessionFactory = VpnSessionFactory()
    private val notificationFactory by lazy {
        VpnNotificationFactory(this) {
            (application as VpnNotificationDestination).vpnNotificationIntent()
        }
    }
    private var operation: Job? = null
    private var trafficJob: Job? = null
    private var failoverJob: Job? = null
    private var host: AndroidVpnHost? = null
    private var activeNode: Node? = null
    private var persistedUpload = 0L
    private var persistedDownload = 0L
    private var lastPersistAt = 0L
    @Volatile private var failoverPrimaryNode: Node? = null
    @Volatile private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        notificationFactory.createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            VpnServiceIntent.ACTION_START -> {
                val raw = intent.getStringExtra(VpnServiceIntent.EXTRA_NODE_RAW_LINK)
                val name = intent.getStringExtra(VpnServiceIntent.EXTRA_NODE_NAME) ?: "自动选择"
                val mode = parseMode(intent.getStringExtra(VpnServiceIntent.EXTRA_PROXY_MODE)) ?: ProxyMode.SMART
                foreground(name, intent.getStringExtra(VpnServiceIntent.EXTRA_NODE_GROUP_NAME), mode)
                if (raw != null) connect(raw, name, mode,
                    ServiceManager.currentNode.value?.takeIf { it.getRawLinkPlain() == raw }) else stopVpn()
            }
            VpnServiceIntent.ACTION_RESTART -> restart(null)
            VpnServiceIntent.ACTION_SET_PROXY_MODE -> parseMode(intent.getStringExtra(VpnServiceIntent.EXTRA_PROXY_MODE))?.let(::restart)
            // Android 通过 sticky/always-on 机制重建服务时，恢复 VPN 前台会话。
            null, SERVICE_INTERFACE -> {
                foreground("恢复连接...", null, ProxyMode.SMART)
                connect("", "自动选择", null)
            }
            else -> {
                foreground("正在停止...", null, ProxyMode.SMART)
                stopVpn()
            }
        }
        return START_STICKY
    }

    private fun foreground(name: String, group: String?, mode: ProxyMode) {
        startForeground(AppConfig.NOTIFICATION_ID, notificationFactory.build(name, group, mode))
    }

    private fun restart(mode: ProxyMode?) {
        val node = failoverPrimaryNode ?: ServiceManager.currentNode.value ?: activeNode
        if (node == null) { stopVpn(); return }
        ServiceManager.notifyRestarting()
        connect(node.getRawLinkPlain(), node.name, mode, node, preserveFailoverState = true)
    }

    private fun connect(
        raw: String,
        name: String,
        mode: ProxyMode?,
        knownNode: Node? = null,
        preserveFailoverState: Boolean = false
    ) {
        val ticket = controller.invalidate()
        val accountAtStart = readAccountIdentity(applicationContext).requestSession()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        operation?.cancel()
        operation = serviceScope.launch {
            operations.withLock {
                if (owner !== this@BoxVpnService) {
                    owner?.let { previous ->
                        previous.controller.invalidate()
                        withContext(NonCancellable) { previous.cleanup() }
                    }
                    owner = this@BoxVpnService
                }
                withContext(NonCancellable) { cleanup() }
                try {
                    ensureActive()
                    NativeSecurityDetector.scanNow(applicationContext)
                    NativeSecurityDetector.checkNetworkRequest()
                    val settingsRepo = ConnectionPreferences(applicationContext)
                    if (mode != null) settingsRepo.setProxyMode(mode)
                    val settings = settingsRepo.getVpnRuntimeSettings()
                    val nodes = persistedConnectionNodes(applicationContext)
                    val node = knownNode ?: nodes.findNode(raw, name)
                    val failoverPreferences = FailoverPreferences(applicationContext)
                    if (!preserveFailoverState) failoverPrimaryNode = node
                    val failoverSettings = failoverPreferences.failoverSettings.first()
                    val failoverCandidates = if (failoverSettings.detection.enabled) {
                        resolveFailoverCandidates(
                            nodes,
                            failoverSettings.transfer.strategy,
                            node.id
                        )
                            .filterNot { it.id == node.id }
                    } else {
                        emptyList()
                    }
                    val prepared = sessionFactory.prepare(
                        applicationContext,
                        node,
                        settings,
                        failoverCandidates
                    )
                    try {
                        ensureActive()
                        val vpnHost = AndroidVpnHost(this@BoxVpnService,
                            onCellular = ServiceManager::notifyCellularNetwork,
                            onNetworkChanged = ServiceManager::notifyNetworkChanged,
                            perAppInboundSettings = settings.perAppInboundSettings)
                        host = vpnHost
                        vpnHost.start()
                        val session = controller.replace(ticket) {
                            sessionFactory.start(applicationContext, serviceScope, prepared, vpnHost) { message ->
                                if (controller.isCurrent(ticket) && !destroyed) {
                                    ServiceManager.runtimeMonitor.stop(runtimeOwner, ticket)
                                    ServiceManager.notifyError(message)
                                    serviceScope.launch(Dispatchers.Main) {
                                        if (controller.isCurrent(ticket)) stopVpn()
                                    }
                                }
                            }
                        }
                        ensureActive()
                        if (!controller.isCurrent(ticket)) throw CancellationException()
                        activeNode = node
                        trafficOwner = accountAtStart
                        uploadTotal = 0
                        downloadTotal = 0
                        persistedUpload = 0
                        persistedDownload = 0
                        lastPersistAt = 0
                        currentNodeName = node.name
                        currentNodeGroupName = node.getConnectionGroupName()
                        currentCore = prepared.selectedCore
                        internalSocksEndpoint = session.endpoint
                        isRunning = true
                        withContext(Dispatchers.Main) {
                            if (!controller.isCurrent(ticket) || destroyed) throw CancellationException()
                            ServiceManager.runtimeMonitor.start(runtimeOwner, ticket)
                            foreground(node.name, currentNodeGroupName, settings.proxyMode)
                            ServiceManager.notifyConnected(node)
                        }
                        failoverJob?.cancel()
                        failoverJob = failoverMonitor.start(
                            serviceScope,
                            failoverPreferences,
                            ticket,
                            node,
                            prepared.outboundNodes,
                            settings.proxyMode,
                            prepared.selectedCore,
                            failoverSettings,
                            prepared.core.request.failoverProbeEndpoints
                        )
                        TrafficReporter.reportPendingAsync(applicationContext, "vpn_connect")
                        trafficJob = serviceScope.launch {
                            var nextReportAt = SystemClock.elapsedRealtime() + TRAFFIC_REPORT_INTERVAL_MS
                            while (isActive && controller.isCurrent(ticket)) {
                                delay(1000)
                                updateTraffic(controller.current?.traffic())
                                val reportDue = SystemClock.elapsedRealtime() >= nextReportAt
                                persistTraffic(force = reportDue)
                                if (reportDue) {
                                    if (isOfficialSourceNode(activeNode)) {
                                        TrafficReporter.reportPendingAsync(applicationContext, "vpn_periodic_30m")
                                    }
                                    nextReportAt = SystemClock.elapsedRealtime() + TRAFFIC_REPORT_INTERVAL_MS
                                }
                                if (controller.isCurrent(ticket)) {
                                    val trafficRate = ServiceManager.runtimeMonitor.sampleTraffic(runtimeOwner, ticket, session)
                                    if (controller.isCurrent(ticket)) {
                                        notificationFactory.update(
                                            currentNodeName ?: name,
                                            currentNodeGroupName,
                                            settings.proxyMode,
                                            trafficRate
                                        )
                                    }
                                }
                            }
                        }
                        Log.i(TAG, "Native VPN started: core=${prepared.selectedCore}, inbound=${prepared.core.inboundMode}")
                    } finally {
                        prepared.close()
                    }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) { cleanup() }
                    throw cancelled
                } catch (error: Exception) {
                    withContext(NonCancellable) { cleanup() }
                    if (controller.isCurrent(ticket)) {
                        Log.e(TAG, "VPN startup failed: " + error.javaClass.simpleName)
                        ServiceManager.notifyError("VPN 启动失败：" + error.message)
                        withContext(Dispatchers.Main) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }
    }

    private suspend fun updateActiveFailoverNode(node: Node, proxyMode: ProxyMode, ticket: Long) {
        if (activeNode?.id != node.id) ServiceManager.runtimeMonitor.outboundChanged(runtimeOwner, ticket)
        activeNode = node
        currentNodeName = node.name
        currentNodeGroupName = node.getConnectionGroupName()
        withContext(Dispatchers.Main) {
            if (controller.isCurrent(ticket)) {
                foreground(node.name, currentNodeGroupName, proxyMode)
                ServiceManager.notifyConnected(node)
            }
        }
    }

    private fun stopVpn() {
        val ticket = controller.invalidate()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        isRunning = false
        operation?.cancel()
        operation = serviceScope.launch {
            operations.withLock {
                withContext(NonCancellable) { cleanup() }
                if (controller.isCurrent(ticket)) withContext(Dispatchers.Main) {
                    ServiceManager.notifyStopped()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun cleanup() {
        if (owner !== this) return
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        failoverJob?.cancelAndJoin()
        failoverJob = null
        trafficJob?.cancelAndJoin()
        trafficJob = null
        val previous = controller.current
        try {
            updateTraffic(previous?.traffic())
            controller.stop()
            updateTraffic(previous?.traffic())
        } finally {
            persistTraffic(true)
            host?.close()
            host = null
            internalSocksEndpoint = null
            isRunning = false
            currentCore = null
            currentNodeName = null
            currentNodeGroupName = null
            activeNode = null
            trafficOwner = null
            ServiceManager.notifyStateChange(isRunning)
            TrafficReporter.reportPendingAsync(applicationContext, "vpn_disconnect")
        }
    }

    private fun updateTraffic(stats: CoreTraffic?) {
        if (!isOfficialSourceNode(activeNode) || stats == null) return
        uploadTotal = maxOf(uploadTotal, stats.upload)
        downloadTotal = maxOf(downloadTotal, stats.download)
    }

    private var trafficOwner: BackendSessionRef? = null

    @Synchronized private fun persistTraffic(force: Boolean) {
        if (!isOfficialSourceNode(activeNode)) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAt < 60_000) return
        val upload = (uploadTotal - persistedUpload).coerceAtLeast(0)
        val download = (downloadTotal - persistedDownload).coerceAtLeast(0)
        if ((upload == 0L && download == 0L) ||
            LocalTrafficUsageStore.addDelta(applicationContext, now, upload, download, trafficOwner)
        ) {
            persistedUpload = uploadTotal
            persistedDownload = downloadTotal
            lastPersistAt = now
        }
    }

    // 仅统计官方订阅节点；私人源节点属于本地分组，不纳入流量汇总和服务器上报。
    private fun isOfficialSourceNode(node: Node?): Boolean =
        node?.source == NodeSource.SUBSCRIPTION && !node.subscriptionSourceId.isNullOrBlank()

    private fun parseMode(value: String?): ProxyMode? = value?.let { runCatching { ProxyMode.valueOf(it) }.getOrNull() }
    override fun onRevoke() { stopVpn() }
    override fun onDestroy() {
        destroyed = true
        controller.invalidate()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        serviceScope.cancel()
        if (owner === this) {
            isRunning = false
            ServiceManager.notifyStopped()
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            operations.withLock {
                cleanup()
                if (owner === this@BoxVpnService) owner = null
            }
            cancel()
        }
        super.onDestroy()
    }
}
