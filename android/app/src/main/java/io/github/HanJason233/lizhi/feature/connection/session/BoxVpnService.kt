package io.github.HanJason233.chimera.service

import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import io.github.HanJason233.lizhi.BuildConfig
import io.github.HanJason233.lizhi.core.database.AppDatabase
import io.github.HanJason233.lizhi.core.engine.*
import io.github.HanJason233.lizhi.core.network.socks.LocalSocksEndpoint
import io.github.HanJason233.lizhi.core.platform.configuration.AppConfig
import io.github.HanJason233.lizhi.core.platform.vpn.AndroidVpnHost
import io.github.HanJason233.lizhi.feature.connection.failover.VpnFailoverMonitor
import io.github.HanJason233.lizhi.feature.connection.failover.countryGroupingNodes
import io.github.HanJason233.lizhi.feature.connection.failover.resolveFailoverCandidates
import io.github.HanJason233.lizhi.feature.connection.notification.VpnNotificationFactory
import io.github.HanJason233.lizhi.feature.connection.session.ServiceManager
import io.github.HanJason233.lizhi.feature.connection.traffic.LocalTrafficUsageStore
import io.github.HanJason233.lizhi.feature.connection.traffic.TrafficReporter
import io.github.HanJason233.lizhi.shared.model.WarehouseGroupingCountryResolver
import io.github.HanJason233.lizhi.feature.settings.data.SettingsRepository
import io.github.HanJason233.lizhi.security.detection.NativeSecurityDetector
import io.github.HanJason233.lizhi.shared.model.Node
import io.github.HanJason233.lizhi.shared.model.NodeGroupKey
import io.github.HanJason233.lizhi.shared.model.NodeSource
import io.github.HanJason233.lizhi.shared.model.NodeType
import io.github.HanJason233.lizhi.shared.model.ProxyCore
import io.github.HanJason233.lizhi.shared.model.ProxyMode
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
        const val ACTION_START = BuildConfig.APPLICATION_ID + ".START_VPN"
        const val ACTION_STOP = BuildConfig.APPLICATION_ID + ".STOP_VPN"
        const val ACTION_RESTART = BuildConfig.APPLICATION_ID + ".RESTART_VPN"
        const val ACTION_SET_PROXY_MODE = BuildConfig.APPLICATION_ID + ".SET_PROXY_MODE"
        const val EXTRA_NODE_RAW_LINK = "node_raw_link"
        const val EXTRA_NODE_NAME = "node_name"
        const val EXTRA_NODE_GROUP_NAME = "node_group_name"
        const val EXTRA_PROXY_MODE = "proxy_mode"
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
    private val failoverMonitor = VpnFailoverMonitor(this, controller, { activeNode }, ::updateActiveFailoverNode)
    private val sessionFactory = VpnSessionFactory()
    private val notificationFactory = VpnNotificationFactory(this)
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
            ACTION_START -> {
                val raw = intent.getStringExtra(EXTRA_NODE_RAW_LINK)
                val name = intent.getStringExtra(EXTRA_NODE_NAME) ?: "自动选择"
                val mode = parseMode(intent.getStringExtra(EXTRA_PROXY_MODE)) ?: ProxyMode.SMART
                foreground(name, intent.getStringExtra(EXTRA_NODE_GROUP_NAME), mode)
                if (raw != null) connect(raw, name, mode,
                    ServiceManager.currentNode.value?.takeIf { it.getRawLinkPlain() == raw }) else stopVpn()
            }
            ACTION_RESTART -> restart(null)
            ACTION_SET_PROXY_MODE -> parseMode(intent.getStringExtra(EXTRA_PROXY_MODE))?.let(::restart)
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
                    val settingsRepo = SettingsRepository(applicationContext)
                    if (mode != null) settingsRepo.setProxyMode(mode)
                    val settings = settingsRepo.getVpnRuntimeSettings()
                    val node = knownNode ?: findNode(raw, name, settingsRepo)
                    if (!preserveFailoverState) failoverPrimaryNode = node
                    val failoverSettings = settingsRepo.failover.failoverSettings.first()
                    val failoverCandidates = if (failoverSettings.detection.enabled) {
                        resolveFailoverCandidates(
                            applicationContext,
                            failoverSettings.transfer.strategy,
                            node.id,
                            settingsRepo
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
                            perAppInboundSettings = settings.perAppInboundSettings)
                        host = vpnHost
                        vpnHost.start()
                        val session = controller.replace(ticket) {
                            sessionFactory.start(applicationContext, serviceScope, prepared, vpnHost) { message ->
                                if (controller.isCurrent(ticket) && !destroyed) {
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
                            foreground(node.name, currentNodeGroupName, settings.proxyMode)
                            ServiceManager.notifyConnected(node)
                        }
                        failoverJob?.cancel()
                        failoverJob = failoverMonitor.start(
                            serviceScope,
                            settingsRepo.failover,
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

    private suspend fun findNode(raw: String, name: String, settings: SettingsRepository): Node {
        val dao = AppDatabase.getInstance(applicationContext).nodeDao()
        val all = dao.getAllNodes().first()
        if (raw.isNotBlank() && name != "自动选择") {
            return all.firstOrNull { it.getRawLinkPlain() == raw } ?: error("所选节点已不存在")
        }
        val selectedId = settings.selectedNodeId.first()
        val selectedGroup = NodeGroupKey.parse(settings.selectedNodeGroupId.first())
        val warehouseCountryCodes = settings.warehouseGroupingCountryCodes.first()
        if (selectedGroup is NodeGroupKey.Country) {
            val regionNodes = countryGroupingNodes(
                dao = dao,
                allNodes = all,
                selectedSourceIds = settings.countryGroupingSourceIds.first()
            )
            val candidates = regionNodes.filter {
                it.getCountryCode() == selectedGroup.countryCode
            }
            candidates.firstOrNull { it.id == selectedId && it.type != NodeType.UNKNOWN }
                ?.let { return it }
            return candidates.firstOrNull {
                it.type != NodeType.UNKNOWN && it.server.isNotBlank() && it.port in 1..65535
            } ?: error("没有可用节点")
        }
        WarehouseGroupingCountryResolver.filter(all, warehouseCountryCodes)
            .firstOrNull { it.id == selectedId && it.type != NodeType.UNKNOWN }
            ?.let { return it }
        val candidates = when (selectedGroup) {
            is NodeGroupKey.Country -> emptyList()
            is NodeGroupKey.Subscription -> {
                val nodes = dao.getSubscriptionNodes().first()
                nodes.filter { it.subscriptionSourceId == selectedGroup.sourceId }.ifEmpty { nodes }
            }
            is NodeGroupKey.Imported -> dao.getNodesByGroup(selectedGroup.groupId).first()
            null -> dao.getSubscriptionNodes().first()
        }
        return WarehouseGroupingCountryResolver
            .filter(candidates, warehouseCountryCodes)
            .firstOrNull { it.type != NodeType.UNKNOWN && it.server.isNotBlank() && it.port in 1..65535 }
            ?: error("没有可用节点")
    }

    private fun stopVpn() {
        val ticket = controller.invalidate()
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
            ServiceManager.notifyStateChange()
            TrafficReporter.reportPendingAsync(applicationContext, "vpn_disconnect")
        }
    }

    private fun updateTraffic(stats: CoreTraffic?) {
        if (!isOfficialSourceNode(activeNode) || stats == null) return
        uploadTotal = maxOf(uploadTotal, stats.upload)
        downloadTotal = maxOf(downloadTotal, stats.download)
    }

    @Synchronized private fun persistTraffic(force: Boolean) {
        if (!isOfficialSourceNode(activeNode)) return
        val now = System.currentTimeMillis()
        if (!force && now - lastPersistAt < 60_000) return
        val upload = (uploadTotal - persistedUpload).coerceAtLeast(0)
        val download = (downloadTotal - persistedDownload).coerceAtLeast(0)
        if ((upload == 0L && download == 0L) || LocalTrafficUsageStore.addDelta(applicationContext, now, upload, download)) {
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
