package io.github.all2next.vpn.app.composition

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.all2next.vpn.core.database.preloadNodeDao
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.platform.security.NativeSecurityActions
import io.github.all2next.vpn.modules.account.api.AccountSession
import io.github.all2next.vpn.modules.account.application.AccountSessionCoordinator
import io.github.all2next.vpn.modules.account.data.AccountManager
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.connection.application.ConnectionController
import io.github.all2next.vpn.modules.connection.application.ConnectionSession
import io.github.all2next.vpn.modules.home.application.HomeDisplaySettings
import io.github.all2next.vpn.modules.home.ui.HomeViewModel
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.modules.node.api.NodeTests
import io.github.all2next.vpn.modules.node.application.NodeCatalog
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import io.github.all2next.vpn.modules.node.data.NodeTestPreferences
import io.github.all2next.vpn.modules.node.data.NodeRepository
import io.github.all2next.vpn.modules.node.testing.data.NodeTestResultsStore
import io.github.all2next.vpn.modules.node.location.NodeLocationSettings
import io.github.all2next.vpn.modules.node.testing.NodeTesting
import io.github.all2next.vpn.modules.notification.api.Notifications
import io.github.all2next.vpn.modules.notification.application.NotificationCenter
import io.github.all2next.vpn.modules.routing.application.RoutingSettingsController
import io.github.all2next.vpn.modules.routing.inbound.ui.PerAppInboundViewModel
import io.github.all2next.vpn.modules.settings.application.AppSettings
import io.github.all2next.vpn.modules.subscription.api.SubscriptionSources
import io.github.all2next.vpn.modules.subscription.application.PersonalSources
import io.github.all2next.vpn.modules.subscription.application.SubscriptionRefresh
import io.github.all2next.vpn.modules.subscription.data.SubscriptionPreferences
import io.github.all2next.vpn.modules.subscription.data.PersonalSourceStore
import io.github.all2next.vpn.modules.subscription.importer.SubscriptionImportService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Owns the activity scope and wires the client subsystems and their startup sequence. */
internal class ClientViewModel(application: Application) : AndroidViewModel(application) {
    private val nodeDao = preloadNodeDao(application, viewModelScope)
    private val nodeRepository = NodeRepository(nodeDao)
    private val nodeTestResults = NodeTestResultsStore(nodeDao)
    private val accountAccess = AccountManager.get(application)
    private val session = ConnectionSession(viewModelScope)
    private val selection = NodeSelectionPreferences(application)
    private val catalog = NodeCatalog(viewModelScope, selection, nodeRepository, session.activeConnectionNode)
    val nodes: NodeGroups = catalog
    val locations = NodeLocationSettings(application, viewModelScope, selection, nodeRepository)

    private val testPreferences = NodeTestPreferences(application)
    private val bandwidthDuration = testPreferences.speedTestDurationMs.stateIn(
        viewModelScope, SharingStarted.Eagerly, AppConfig.AUTO_TEST_BANDWIDTH_DURATION_MS
    )
    private val bandwidthUrl = testPreferences.speedTestDownloadUrl.stateIn(
        viewModelScope, SharingStarted.Eagerly, AppConfig.SPEED_TEST_DOWNLOAD_URL
    )
    val homeSettings = HomeDisplaySettings(viewModelScope, application)
    private val connectionControl = ConnectionController(
        application, viewModelScope, nodes, bandwidthDuration, bandwidthUrl,
        homeSettings.ipAddressTestSettings
    )
    val connection: ConnectionActions = connectionControl
    val nodeTests: NodeTests = NodeTesting(
        application = application,
        scope = viewModelScope,
        preferences = testPreferences,
        selection = selection,
        resultsStore = nodeTestResults,
        repository = nodeRepository,
        currentNodeListSnapshot = catalog::currentNodeListSnapshot,
        currentNode = nodes.currentNode,
        activeConnectionNode = session.activeConnectionNode,
        protocolCoreSettings = connection.protocolCoreSettings,
        hysteriaUpMbps = connection.hysteriaUpMbps,
        hysteriaDownMbps = connection.hysteriaDownMbps,
        speedTestDownloadUrl = bandwidthUrl,
        speedTestDurationMs = bandwidthDuration,
        activePhysicalNetwork = session::activePhysicalNetwork
    )
    val settings = AppSettings(application, viewModelScope)
    val routing = RoutingSettingsController(viewModelScope, application, connectionControl::restartVpnIfNeeded)
    private val subscriptionPreferences = SubscriptionPreferences(application)
    private val personalSources = PersonalSources(
        context = application,
        scope = viewModelScope,
        selection = catalog,
        store = PersonalSourceStore(nodeDao),
        subscriptionImportService = SubscriptionImportService(),
        nodeCompatibilityCheck = connectionControl::isNodeCoreConfigCompatible,
        isTesting = nodeTests.isTesting,
        activeConnectionNode = session.activeConnectionNode,
        preferences = subscriptionPreferences
    )
    private val subscriptionRefresh = SubscriptionRefresh(
        context = application,
        scope = viewModelScope,
        preferences = subscriptionPreferences,
        serviceRequestTimeoutMs = settings.requestTimeoutChanges,
        accountManager = accountAccess,
        inventory = nodeRepository,
        selection = catalog,
        activeConnectionNode = session.activeConnectionNode,
        isTesting = nodeTests.isTesting,
        personal = personalSources,
        onNodesPersisted = locations::schedule,
        scheduleCachedNodeLocations = locations::scheduleCachedNodes
    )
    val subscriptions: SubscriptionSources = subscriptionRefresh
    val account: AccountSession = AccountSessionCoordinator(
        scope = viewModelScope,
        accountManager = accountAccess,
        serviceRequestTimeoutMs = settings.serviceRequestTimeoutMs,
        vpnState = connection.vpnState,
        refreshSubscriptions = subscriptionRefresh::refreshAfterAccountChange,
        loadStartupData = subscriptionRefresh::loadStartupDataAfterAuthentication,
        clearLocalData = { clearLocalAccountData(application) }
    )
    val notifications: Notifications = NotificationCenter(viewModelScope, accountAccess)

    init {
        locations.observeChanges()
        viewModelScope.launch {
            accountAccess.sessionStatus.collect { state ->
                notifications.clearClientNotifications()
                if (state.ref != null) NativeSecurityActions.flushPendingFindings(application)
            }
        }
        viewModelScope.launch {
            try {
                catalog.markInitialized()
                subscriptionRefresh.loadCachedSubscriptionList()
                if (!accountAccess.isOfflineMode() && accountAccess.currentAccount() != null) {
                    subscriptionRefresh.loadStartupDataAfterAuthentication()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("ClientViewModel", "Startup preload failed", error)
            }
        }
    }

    fun createHomeViewModel() = HomeViewModel(
        connection, nodes, nodeTests, subscriptions, homeSettings, settings.skinSettings, locations
    )

    fun createPerAppInboundViewModel() = PerAppInboundViewModel(
        getApplication(), accountAccess::isOfflineMode, connectionControl::applyPerAppRouting
    )

    override fun onCleared() {
        connectionControl.dispose()
        super.onCleared()
    }
}
