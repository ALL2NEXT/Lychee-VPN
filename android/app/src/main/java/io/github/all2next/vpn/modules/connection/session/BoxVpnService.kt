package io.github.all2next.vpn.modules.connection.session

import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import io.github.all2next.vpn.core.engine.*
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.platform.vpn.AndroidVpnHost
import io.github.all2next.vpn.core.platform.vpn.VpnInterfaceException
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
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.modules.connection.data.FailoverPreferences
import io.github.all2next.vpn.modules.node.api.persistedConnectionNodes
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.FailoverRuntimeState
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.VpnState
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
    private val connection = ServiceManager.connection
    private val runtimeOwner = Any()
    private val failoverMonitor = VpnFailoverMonitor(this, controller, { activeNode }, ::updateActiveFailoverNode)
    private val sessionFactory = VpnSessionFactory()
    private val notificationFactory by lazy {
        VpnNotificationFactory(this) {
            (application as VpnNotificationDestination).vpnNotificationIntent()
        }
    }
    private var operation: Job? = null
    private var serviceRequestId: Long? = null
    private var lastStartId = 0
    private var foregroundActive = false
    private var trafficJob: Job? = null
    private var failoverJob: Job? = null
    private var host: AndroidVpnHost? = null
    @Volatile private var activeNode: Node? = null
    private var persistedUpload = 0L
    private var persistedDownload = 0L
    private var lastPersistAt = 0L
    @Volatile private var failoverPrimaryNode: Node? = null
    @Volatile private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch(Dispatchers.Main.immediate) {
            connection.serviceStop.collect { id ->
                if (id != null && id == serviceRequestId) stopVpn(id)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val id = intent?.getLongExtra(VpnServiceIntent.EXTRA_REQUEST_ID, Long.MIN_VALUE)
        when (intent?.action) {
            VpnServiceIntent.ACTION_START -> {
                val mode = parseMode(intent.getStringExtra(VpnServiceIntent.EXTRA_PROXY_MODE)) ?: ProxyMode.SMART
                val node = id?.let(connection::acceptStart)
                if (node != null) startConnection(checkNotNull(id), node, mode)
                else acknowledgeObsoleteStart()
            }
            VpnServiceIntent.ACTION_RESTART, VpnServiceIntent.ACTION_SET_PROXY_MODE -> {
                if (id != null && id == serviceRequestId) {
                    restart(parseMode(intent.getStringExtra(VpnServiceIntent.EXTRA_PROXY_MODE)))
                } else if (serviceRequestId == null) {
                    stopForegroundAndSelf()
                }
            }
            VpnServiceIntent.ACTION_STOP -> {
                if (id != null && id == serviceRequestId) connection.stopService(id)
                else if (serviceRequestId == null) stopForegroundAndSelf()
            }
            null, SERVICE_INTERFACE -> {
                val restoreId = connection.beginServiceStart(restore = true)
                if (restoreId != null) startConnection(restoreId, null, null)
                else if (serviceRequestId == null) acknowledgeObsoleteStart()
            }
            else -> if (serviceRequestId == null) {
                stopForegroundAndSelf()
            }
        }
        return if (serviceRequestId != null && connection.serviceStop.value == null) START_STICKY else START_NOT_STICKY
    }

    private fun acknowledgeObsoleteStart() {
        // A cancelled startForegroundService call may still be delivered by Android.
        if (!foregroundActive) {
            runCatching { foreground("正在停止…", null, ProxyMode.SMART, Long.MIN_VALUE) }
                .onFailure { logFailure("Foreground acknowledgement", it) }
        }
        if (serviceRequestId == null) stopForegroundAndSelf()
    }

    private fun foreground(name: String, group: String?, mode: ProxyMode, id: Long) {
        if (!foregroundActive) notificationFactory.createChannel()
        startForeground(AppConfig.NOTIFICATION_ID, notificationFactory.build(name, group, mode, id))
        foregroundActive = true
    }

    private fun restart(mode: ProxyMode?) {
        val node = failoverPrimaryNode ?: connection.currentNode.value ?: return
        val id = connection.beginServiceStart(restore = false) ?: return
        startConnection(id, node, mode, preserveFailoverState = true)
    }

    private fun startConnection(id: Long, node: Node?, mode: ProxyMode?, preserveFailoverState: Boolean = false) {
        serviceRequestId = id
        try {
            foreground(node?.name ?: "恢复连接…", node?.getConnectionGroupName(), mode ?: ProxyMode.SMART, id)
            connect(id, mode, node, preserveFailoverState)
        } catch (cancelled: CancellationException) {
            connection.stopService(id)
            throw cancelled
        } catch (error: Exception) {
            logFailure("Foreground VPN startup", error)
            connection.stopService(id, ConnectionProblem.SERVICE_START_FAILED)
            if (!foregroundActive) stopForegroundAndSelf()
        }
    }

    private fun connect(
        id: Long,
        mode: ProxyMode?,
        knownNode: Node? = null,
        preserveFailoverState: Boolean = false
    ) {
        val ticket = controller.invalidate()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        if (owner === this) isRunning = false
        operation?.cancel()
        operation = serviceScope.launch {
            operations.withLock {
                var problem = ConnectionProblem.SERVICE_START_FAILED
                try {
                    withContext(NonCancellable) {
                        if (owner !== this@BoxVpnService) {
                            owner?.let { previous ->
                                previous.controller.invalidate()
                                previous.cleanup()
                            }
                            owner = this@BoxVpnService
                        } else {
                            cleanup()
                        }
                    }
                    ensureActive()
                    NativeSecurityDetector.checkNetworkRequest()
                    val accountAtStart = readAccountIdentity(applicationContext).requestSession()
                    val settingsRepo = ConnectionPreferences(applicationContext)
                    if (mode != null) settingsRepo.setProxyMode(mode)
                    val settings = settingsRepo.getVpnRuntimeSettings()
                    val nodes = persistedConnectionNodes(applicationContext)
                    val node = knownNode ?: nodes.findNode("", "自动选择")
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
                    problem = ConnectionProblem.CORE_INIT_FAILED
                    val prepared = sessionFactory.prepare(
                        applicationContext,
                        node,
                        settings,
                        failoverCandidates
                    )
                    try {
                        ensureActive()
                        problem = ConnectionProblem.VPN_INIT_FAILED
                        val vpnHost = AndroidVpnHost(this@BoxVpnService,
                            onCellular = ServiceManager::notifyCellularNetwork,
                            onNetworkChanged = ServiceManager::notifyNetworkChanged,
                            perAppInboundSettings = settings.perAppInboundSettings)
                        host = vpnHost
                        vpnHost.start()
                        problem = ConnectionProblem.CORE_INIT_FAILED
                        val session = controller.replace(ticket) {
                            sessionFactory.start(applicationContext, serviceScope, prepared, vpnHost) {
                                serviceScope.launch(Dispatchers.Main) {
                                    val failure = if (connection.vpnState.value == VpnState.CONNECTING) {
                                        ConnectionProblem.CORE_INIT_FAILED
                                    } else {
                                        ConnectionProblem.INTERRUPTED
                                    }
                                    failConnection(id, ticket, failure)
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
                        withContext(Dispatchers.Main) {
                            if (!controller.isCurrent(ticket) || destroyed) throw CancellationException()
                            problem = ConnectionProblem.SERVICE_START_FAILED
                            foreground(node.name, currentNodeGroupName, settings.proxyMode, id)
                            ServiceManager.runtimeMonitor.start(runtimeOwner, ticket)
                            isRunning = true
                            if (!connection.connected(id, node)) {
                                isRunning = false
                                throw CancellationException()
                            }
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
            if (accountAtStart != null) launch {
                monitorVpnSession(readAccountIdentity(applicationContext), accountAtStart) {
                    withContext(Dispatchers.Main) {
                        if (controller.isCurrent(ticket) && serviceRequestId == id) connection.stopService(id)
                    }
                }
            }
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
                                    withContext(Dispatchers.Main) {
                                        if (isRunning && controller.isCurrent(ticket)) {
                                            notificationFactory.update(
                                                currentNodeName ?: node.name,
                                                currentNodeGroupName,
                                                settings.proxyMode,
                                                id,
                                                trafficRate
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Log.i(TAG, "Native VPN started: core=${prepared.selectedCore}, inbound=${prepared.core.inboundMode}")
                    } finally {
                        prepared.close()
                    }
                } catch (timeout: TimeoutCancellationException) {
                    logFailure("VPN startup timeout", timeout)
                    withContext(Dispatchers.Main) { failConnection(id, ticket, ConnectionProblem.TIMED_OUT) }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable + Dispatchers.Main) {
                        failConnection(id, ticket, ConnectionProblem.INTERRUPTED)
                    }
                    throw cancelled
                } catch (error: Exception) {
                    logFailure("VPN startup (${problem.name})", error)
                    withContext(Dispatchers.Main) {
                        val detail = (error as? io.github.all2next.vpn.core.engine.CoreSelectionFailure)?.message
                        failConnection(id, ticket, if (error is VpnInterfaceException) ConnectionProblem.VPN_INIT_FAILED else problem, detail)
                    }
                }
            }
        }
    }

    private fun failConnection(id: Long, ticket: Long, problem: ConnectionProblem, detail: String? = null) {
        if (!destroyed && controller.isCurrent(ticket) && serviceRequestId == id) {
            connection.stopService(id, problem, detail)
        }
    }

    private suspend fun updateActiveFailoverNode(node: Node, proxyMode: ProxyMode, ticket: Long) {
        withContext(Dispatchers.Main) {
            val id = serviceRequestId ?: return@withContext
            if (!controller.isCurrent(ticket) || !isRunning) return@withContext
            if (activeNode?.id != node.id) ServiceManager.runtimeMonitor.outboundChanged(runtimeOwner, ticket)
            activeNode = node
            currentNodeName = node.name
            currentNodeGroupName = node.getConnectionGroupName()
            connection.updateRunningNode(id, node)
            runCatching { foreground(node.name, currentNodeGroupName, proxyMode, id) }
                .onFailure { logFailure("Failover notification update", it) }
        }
    }

    private fun stopVpn(id: Long) {
        val ticket = controller.invalidate()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        if (owner === this) isRunning = false
        operation?.cancel()
        operation = serviceScope.launch {
            val cleaned = operations.withLock { withContext(NonCancellable) { cleanupSafely() } }
            withContext(Dispatchers.Main) {
                if (controller.isCurrent(ticket) && !destroyed) {
                    stopForegroundAndSelf()
                    serviceRequestId = null
                    endService(id, cleaned)
                }
            }
        }
    }

    private fun stopForegroundAndSelf() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (error: RuntimeException) {
            logFailure("VPN foreground removal", error)
        } finally {
            foregroundActive = false
            stopSelfResult(lastStartId)
        }
    }

    private fun endService(id: Long, cleaned: Boolean) {
        if (!connection.serviceEnded(id, cleanupFailed = !cleaned)) return
        ServiceManager.clearCellularWarning()
        ServiceManager.notifyFailoverStatus(FailoverRuntimeState.DISABLED, "VPN 已断开", activeNodeId = null)
    }

    private suspend fun cleanupSafely(): Boolean = try {
        cleanup()
        true
    } catch (error: Exception) {
        logFailure("VPN cleanup", error)
        false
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
            try {
                updateTraffic(previous?.traffic())
            } finally {
                controller.stop()
            }
            updateTraffic(previous?.traffic())
        } finally {
            runCatching { persistTraffic(true) }.onFailure { logFailure("VPN traffic persistence", it) }
            runCatching { host?.close() }.onFailure { logFailure("VPN interface close", it) }
            host = null
            internalSocksEndpoint = null
            isRunning = false
            currentCore = null
            currentNodeName = null
            currentNodeGroupName = null
            activeNode = null
            trafficOwner = null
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
    private fun logFailure(stage: String, error: Throwable) {
        Log.w(TAG, "$stage failed (${error.javaClass.simpleName})")
    }

    override fun onRevoke() {
        serviceScope.launch(Dispatchers.Main.immediate) {
            serviceRequestId?.let { connection.stopService(it, ConnectionProblem.PERMISSION_DENIED) }
        }
    }

    override fun onDestroy() {
        destroyed = true
        val id = serviceRequestId
        controller.invalidate()
        ServiceManager.runtimeMonitor.stop(runtimeOwner)
        serviceScope.cancel()
        if (owner === this) isRunning = false
        if (id != null) connection.stopService(id, ConnectionProblem.INTERRUPTED)
        CoroutineScope(Dispatchers.IO).launch {
            val cleaned = operations.withLock {
                val success = cleanupSafely()
                if (success && owner === this@BoxVpnService) owner = null
                success
            }
            if (id != null) withContext(Dispatchers.Main) { endService(id, cleaned) }
        }
        super.onDestroy()
    }
}
