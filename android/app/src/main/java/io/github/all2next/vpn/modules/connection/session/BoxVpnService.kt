package io.github.all2next.vpn.modules.connection.session

import android.app.Notification
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import io.github.all2next.vpn.core.engine.*
import io.github.all2next.vpn.core.network.socks.LocalSocksEndpoint
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.platform.vpn.AndroidVpnHost
import io.github.all2next.vpn.core.platform.vpn.VpnInterfaceException
import io.github.all2next.vpn.modules.connection.notification.VpnNotificationFactory
import io.github.all2next.vpn.modules.connection.traffic.LocalTrafficUsageStore
import io.github.all2next.vpn.modules.account.api.readAccountIdentity
import io.github.all2next.vpn.shared.model.BackendSessionRef
import io.github.all2next.vpn.modules.connection.traffic.TrafficReporter
import io.github.all2next.vpn.core.platform.security.NativeSecurityDetector
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.modules.connection.api.VpnNotificationDestination
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.data.ConnectionPreferences
import io.github.all2next.vpn.modules.node.api.persistedConnectionNodes
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.RoutingModes
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.*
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
    private var host: AndroidVpnHost? = null
    private var runtimeJob: Job? = null
    private var runningSession: RunningVpnSession? = null
    private var runtimeSession: RuntimeSession? = null
    private var activePool: ConnectionPool? = null
    private var activeRuntimeSettings: VpnRuntimeSettings? = null
    private var persistedUpload = 0L
    private var persistedDownload = 0L
    private var lastPersistAt = 0L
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
                val node = id?.let(connection::acceptStart)
                if (node != null) startConnection(checkNotNull(id), node)
                else acknowledgeObsoleteStart()
            }
            VpnServiceIntent.ACTION_RESTART, VpnServiceIntent.ACTION_SET_PROXY_MODE -> {
                if (id != null && id == serviceRequestId) {
                    if (intent.action == VpnServiceIntent.ACTION_SET_PROXY_MODE) {
                        parseMode(intent.getStringExtra(VpnServiceIntent.EXTRA_PROXY_MODE))?.let {
                            connection.changeMode?.invoke(it, false)
                        }
                    } else restart()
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
                if (restoreId != null) startConnection(restoreId, null)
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
            runCatching { foreground(notificationFactory.connecting("正在停止…", null, null)) }
                .onFailure { logFailure("Foreground acknowledgement", it) }
        }
        if (serviceRequestId == null) stopForegroundAndSelf()
    }

    private fun foreground(notification: Notification) {
        if (!foregroundActive) notificationFactory.createChannel()
        startForeground(AppConfig.NOTIFICATION_ID, notification)
        foregroundActive = true
    }

    private fun restart() {
        val target = connection.runtime.value?.rebuildTarget() ?: return
        if (connection.switchLoaded(target)) return
        val id = connection.beginServiceStart(restore = false) ?: return
        startConnection(id, target, restarting = true)
    }

    private fun startConnection(id: Long, target: ConnectionTarget?, restarting: Boolean = false) {
        serviceRequestId = id
        try {
            val status = when {
                target == null -> "正在恢复连接…"
                restarting -> "正在重连…"
                else -> "正在连接…"
            }
            foreground(notificationFactory.connecting(status, target?.nodeId, id))
            connect(id, target)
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
        target: ConnectionTarget?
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
                    val snapshot = settingsRepo.getVpnRuntimeSettings()
                    val inventory = persistedConnectionNodes(applicationContext)
                    val connectionSettings = snapshot.connection
                    val pool = inventory.load(connectionSettings, target)
                    problem = ConnectionProblem.NO_NODES
                    val direct = snapshot.proxyMode == ProxyMode.DIRECT
                    check(direct || pool.nodes.isNotEmpty())
                    val missing = target?.nodeId != null &&
                        pool.nodes.values.none { it.id == target.nodeId }
                    check(direct || !missing || target?.reload == true) { "所选节点已失效" }
                    val validTarget = target.takeUnless { direct && (pool.nodes.isEmpty() || missing) }
                    val apps = snapshot.perAppInboundSettings
                    problem = ConnectionProblem.EMPTY_ALLOWLIST
                    check(!apps.enabled || apps.bypassMode || apps.selectedPackages.any { it != packageName })
                    val activeGroup = pool.group
                        ?: validTarget?.group
                        ?: connectionSettings.selectedGroup
                    val settings = snapshot.copy(
                        connection = connectionSettings.withTarget(activeGroup, validTarget)
                    )
                    problem = ConnectionProblem.CORE_INIT_FAILED
                    val prepared = sessionFactory.prepare(applicationContext, pool, settings)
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
                        val running = session as RunningVpnSession
                        val runtime = RuntimeSession(
                            id, running.control, inventory, pool, settings.connection,
                            activeGroup = checkNotNull(activeGroup),
                            standaloneId = null,
                            connection = connection,
                            modes = RoutingModes(
                                settings.proxyMode,
                                settings.lanInbound.proxyMode.takeIf {
                                    settings.lanInbound.enabled
                                }
                            ),
                            saveModes = settingsRepo::saveModes,
                            onRoute = notificationFactory::updateRoute
                        )
                        val initial = runtime.initialize(persist = true)

                        trafficOwner = accountAtStart
                        uploadTotal = 0
                        downloadTotal = 0
                        persistedUpload = 0
                        persistedDownload = 0
                        lastPersistAt = 0
                        internalSocksEndpoint = session.endpoint
                        runningSession = running
                        runtimeSession = runtime
                        activePool = pool
                        activeRuntimeSettings = settings
                        withContext(Dispatchers.Main) {
                            if (!controller.isCurrent(ticket) || destroyed) throw CancellationException()
                            problem = ConnectionProblem.SERVICE_START_FAILED
                            foreground(notificationFactory.connected(initial.exit()?.name ?: "等待内核状态", settings.proxyMode, id))
                            ServiceManager.runtimeMonitor.start(runtimeOwner, ticket)
                            isRunning = true
                            if (!connection.connected(id, initial)) {
                                isRunning = false
                                throw CancellationException()
                            }
                            connection.switch = { revision, nextTarget ->
                                serviceScope.launch {
                                    handleConnectionSwitch(
                                        id, ticket, revision, nextTarget
                                    )
                                }
                            }
                            runtimeJob = runtime.start(serviceScope)
                        }
                        TrafficReporter.reportPendingAsync(applicationContext, "vpn_connect")
                        trafficJob = serviceScope.launch {
                            var nextReportAt = SystemClock.elapsedRealtime() + TRAFFIC_REPORT_INTERVAL_MS
                            while (isActive && controller.isCurrent(ticket)) {
                                delay(1000)
                                updateTraffic(controller.current?.officialTraffic())
                                val reportDue = SystemClock.elapsedRealtime() >= nextReportAt
                                persistTraffic(force = reportDue)
                                if (reportDue) {
                                    TrafficReporter.reportPendingAsync(applicationContext, "vpn_periodic_30m")
                                    nextReportAt = SystemClock.elapsedRealtime() + TRAFFIC_REPORT_INTERVAL_MS
                                }
                                if (controller.isCurrent(ticket)) {
                                    val traffic = ServiceManager.runtimeMonitor.sampleTraffic(runtimeOwner, ticket, session)
                                    withContext(Dispatchers.Main) {
                                        if (traffic != null && isRunning && controller.isCurrent(ticket)) {
                                            notificationFactory.updateTraffic(traffic)
                                        }
                                    }
                                }
                            }
                        }
                        Log.i(TAG, "Native VPN started: core=sing-box, inbound=${prepared.core.inboundMode}")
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

    private suspend fun handleConnectionSwitch(
        id: Long,
        ticket: Long,
        revision: Long,
        target: ConnectionTarget
    ) {
        if (!withContext(Dispatchers.Main) { connection.revision == revision }) return
        operations.withLock {
            if (!controller.isCurrent(ticket) || serviceRequestId != id) return
            val currentPool = activePool ?: return
            val currentRuntime = runtimeSession ?: return
            if (!target.reload && target.group == currentPool.group) {
                try {
                    currentRuntime.select(target)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (withContext(Dispatchers.Main) { connection.revision == revision }) {
                        connection.report(ConnectionProblem.SWITCH_FAILED)
                    }
                }
                return
            }
            reloadRunningSession(id, ticket, revision, target)
        }
    }

    private suspend fun reloadRunningSession(
        id: Long,
        ticket: Long,
        revision: Long,
        target: ConnectionTarget
    ) {
        val running = runningSession ?: return
        val currentPool = activePool ?: return
        val currentSettings = activeRuntimeSettings ?: return
        val targetGroup = target.group ?: currentPool.group ?: return
        if (!controller.isCurrent(ticket) || serviceRequestId != id) return

        val settingsRepo = ConnectionPreferences(applicationContext)
        val inventory = persistedConnectionNodes(applicationContext)
        val snapshot = settingsRepo.getVpnRuntimeSettings()
        val requestedConnection = snapshot.connection.withTarget(targetGroup, target)
        val replacementPool = inventory.load(requestedConnection, target)
        if (replacementPool.nodes.isEmpty()) {
            connection.report(ConnectionProblem.NO_NODES)
            return
        }
        if (target.nodeId != null && target.reload != true &&
            replacementPool.nodes.values.none { it.id == target.nodeId }
        ) {
            connection.report(ConnectionProblem.SWITCH_FAILED)
            return
        }
        val replacementSettings = snapshot.copy(
            connection = requestedConnection.withTarget(
                replacementPool.group ?: targetGroup,
                target
            )
        )
        val resolvedGroup = replacementPool.group ?: targetGroup

        var replacement: PreparedVpnSession? = null
        var fallback: PreparedVpnSession? = null
        try {
            replacement = sessionFactory.prepareReload(
                applicationContext,
                replacementPool,
                replacementSettings,
                running.endpoint,
                running.control
            )
            fallback = sessionFactory.prepareReload(
                applicationContext,
                currentPool,
                currentSettings,
                running.endpoint,
                running.control
            )
            if (!controller.isCurrent(ticket) || serviceRequestId != id ||
                !withContext(Dispatchers.Main) { connection.revision == revision }
            ) {
                return
            }
            runtimeJob?.cancelAndJoin()
            runtimeJob = null
            sessionFactory.reload(
                applicationContext,
                serviceScope,
                running,
                replacement,
                fallback,
                checkNotNull(host),
                { message -> Log.w(TAG, "VPN core reload callback: $message") }
            )
            val replacementRuntime = RuntimeSession(
                id,
                running.control,
                inventory,
                replacementPool,
                replacementSettings.connection,
                resolvedGroup,
                standaloneId = null,
                connection = connection,
                modes = RoutingModes(
                    replacementSettings.proxyMode,
                    replacementSettings.lanInbound.proxyMode.takeIf {
                        replacementSettings.lanInbound.enabled
                    }
                ),
                saveModes = settingsRepo::saveModes,
                onRoute = notificationFactory::updateRoute
            )
            val initial = replacementRuntime.initialize(persist = true)
            activePool = replacementPool
            activeRuntimeSettings = replacementSettings
            runtimeSession = replacementRuntime
            connection.publish(id, initial)
            runtimeJob = replacementRuntime.start(serviceScope)
            withContext(Dispatchers.Main) {
                if (controller.isCurrent(ticket) && serviceRequestId == id) {
                    foreground(
                        notificationFactory.connected(
                            initial.exit()?.name ?: "等待内核状态",
                            replacementSettings.proxyMode,
                            id
                        )
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logFailure("VPN connection group reload", error)
            if (running.usable) {
                val restored = RuntimeSession(
                    id,
                    running.control,
                    inventory,
                    currentPool,
                    currentSettings.connection,
                    currentPool.group ?: targetGroup,
                    standaloneId = null,
                    connection = connection,
                    modes = RoutingModes(
                        currentSettings.proxyMode,
                        currentSettings.lanInbound.proxyMode.takeIf {
                            currentSettings.lanInbound.enabled
                        }
                    ),
                    saveModes = settingsRepo::saveModes,
                    onRoute = notificationFactory::updateRoute
                )
                val restoredState = runCatching { restored.initialize(persist = false) }.getOrNull()
                if (restoredState != null) {
                    runtimeSession = restored
                    connection.publish(id, restoredState)
                    runtimeJob = restored.start(serviceScope)
                    connection.report(ConnectionProblem.SWITCH_FAILED)
                } else {
                    failConnection(id, ticket, ConnectionProblem.SWITCH_FAILED)
                }
            } else {
                failConnection(id, ticket, ConnectionProblem.SWITCH_FAILED)
            }
        } finally {
            replacement?.close()
            fallback?.close()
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
        runtimeJob?.cancelAndJoin()
        runtimeJob = null
        runtimeSession = null
        runningSession = null
        activePool = null
        activeRuntimeSettings = null
        trafficJob?.cancelAndJoin()
        trafficJob = null
        val previous = controller.current
        try {
            try {
                updateTraffic(previous?.officialTraffic())
            } finally {
                controller.stop()
            }
            updateTraffic(previous?.officialTraffic())
        } finally {
            runCatching { persistTraffic(true) }.onFailure { logFailure("VPN traffic persistence", it) }
            runCatching { host?.close() }.onFailure { logFailure("VPN interface close", it) }
            host = null
            internalSocksEndpoint = null
            connection.switch = null
            isRunning = false
            trafficOwner = null
            TrafficReporter.reportPendingAsync(applicationContext, "vpn_disconnect")
        }
    }

    private fun updateTraffic(stats: CoreTraffic?) {
        if (stats == null) return
        uploadTotal = maxOf(uploadTotal, stats.upload)
        downloadTotal = maxOf(downloadTotal, stats.download)
    }

    private var trafficOwner: BackendSessionRef? = null

    @Synchronized private fun persistTraffic(force: Boolean) {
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

private fun ConnectionSettings.withTarget(
    group: NodeGroupKey?,
    target: ConnectionTarget?
): ConnectionSettings {
    if (group == null) return this
    val automatic = target?.automatic ?: isAutomatic(group)
    val nodeId = target?.nodeId ?: manualNodeId(group)
    return copy(
        selectedGroup = group,
        manualNodeIds = nodeId?.let { manualNodeIds + (group.value to it) }
            ?: manualNodeIds,
        automaticGroups = if (automatic) automaticGroups + group.value
        else automaticGroups - group.value
    )
}
