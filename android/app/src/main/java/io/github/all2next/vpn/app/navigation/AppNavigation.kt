package io.github.all2next.vpn.app.navigation

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.all2next.vpn.app.navigation.AppRoute
import io.github.all2next.vpn.app.navigation.settings.AccountSettingsPage
import io.github.all2next.vpn.app.navigation.settings.AccountSettingsScreen
import io.github.all2next.vpn.modules.account.ui.StartupAccountScreen
import io.github.all2next.vpn.app.composition.ClientViewModel
import io.github.all2next.vpn.modules.home.ui.HomeViewModel
import io.github.all2next.vpn.modules.subscription.ui.grouping.NodeGroupingScreenState
import io.github.all2next.vpn.modules.home.ui.HomeDestination
import io.github.all2next.vpn.modules.home.ui.LocalHomeNavigationContentBottomPadding
import io.github.all2next.vpn.modules.home.ui.HomeNavigationLayout
import io.github.all2next.vpn.modules.home.ui.MainScreen
import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupCreateResult
import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupEditResult
import io.github.all2next.vpn.modules.subscription.ui.grouping.NodeGroupingDestination
import io.github.all2next.vpn.modules.subscription.ui.grouping.NodeGroupingDetailRequest
import io.github.all2next.vpn.modules.node.location.ui.RegionLookupSettingsScreen
import io.github.all2next.vpn.modules.node.testing.ui.SpeedTestSettingsScreen
import io.github.all2next.vpn.modules.routing.assets.ui.RoutingAssetsScreen
import io.github.all2next.vpn.modules.routing.assets.ui.RoutingAssetsViewModel
import io.github.all2next.vpn.modules.routing.inbound.ui.PerAppInboundScreen
import io.github.all2next.vpn.modules.routing.inbound.ui.PerAppInboundViewModel
import io.github.all2next.vpn.modules.routing.ui.CoreRoutingScreen
import io.github.all2next.vpn.modules.routing.ui.DnsSettingsScreen
import io.github.all2next.vpn.modules.connection.ui.FailoverSettingsScreen
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.ui.HysteriaBandwidthSettingsContent
import io.github.all2next.vpn.modules.connection.ui.LanSharingScreen
import io.github.all2next.vpn.modules.connection.ui.VpnInboundSettingsContent
import io.github.all2next.vpn.modules.routing.ui.SplitRoutingSettingsScreen
import io.github.all2next.vpn.modules.settings.ui.CoreSettingsScreen
import io.github.all2next.vpn.modules.settings.ui.NetworkSettingsScreen
import io.github.all2next.vpn.modules.settings.ui.SkinSettingsScreen
import io.github.all2next.vpn.modules.subscription.importer.ui.QrScannerScreen
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeGroupingMode
import io.github.all2next.vpn.shared.model.PersonalSourceUserAgentMode
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.ui.theme.AppTheme
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

@Composable
internal fun AppNavigation(
    activity: ComponentActivity,
    client: ClientViewModel
) {
    val home: HomeViewModel = viewModel { client.createHomeViewModel() }
    val grouping = remember(client) {
        NodeGroupingScreenState(
            client.nodes, client.nodeTests, client.subscriptions, client.settings.skinSettings,
            client.connection.protocolCoreSettings
        )
    }
    val skinSettings by client.settings.skinSettings.collectAsStateWithLifecycle()
    val registrationSettings by client.account.registrationSettings.collectAsStateWithLifecycle()
    val startupAccountAuthenticated by
        client.account.startupAccountAuthenticated.collectAsStateWithLifecycle()
    val isStartupAccountActionInProgress by
        client.account.isStartupAccountActionInProgress.collectAsStateWithLifecycle()
    val accountMessage by client.account.accountMessage.collectAsStateWithLifecycle()
    val loginChallenge by client.account.loginChallenge.collectAsStateWithLifecycle()
    AppTheme(skinSettings = skinSettings) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MonetThemeOverlay.screenBackground
        ) {
            val navController = rememberNavController()
            var scannedSubscriptionText by rememberSaveable { mutableStateOf<String?>(null) }
            var scannedRoutingAssetUrl by rememberSaveable { mutableStateOf<String?>(null) }
            var routingAssetQrScanTarget by rememberSaveable { mutableStateOf(false) }
            val navigateTo: (String) -> Unit = { route ->
                    navController.navigate(route) {
                        launchSingleTop = true
                    }
                }
                val createSubscriptionGroup: (String?, (Boolean) -> Unit) -> Unit =
                    { input, onComplete ->
                        client.subscriptions.createSubscriptionGroup(input) { result, importedCount, createdGroupCount, failedGroupCount ->
                            val message = when (result) {
                                SubscriptionGroupCreateResult.CREATED ->
                                    if (importedCount > 0) {
                                        "已添加订阅组，导入${importedCount}个节点"
                                    } else {
                                        "订阅组已创建"
                                    }
                                SubscriptionGroupCreateResult.MULTIPLE_CREATED ->
                                    "已分别创建${createdGroupCount}个私人源，共导入${importedCount}个节点"
                                SubscriptionGroupCreateResult.PARTIAL_CREATED ->
                                    "成功创建${createdGroupCount}个私人源，${failedGroupCount}个来源未能导入，共导入${importedCount}个节点"
                                SubscriptionGroupCreateResult.INVALID ->
                                    "未找到可导入节点或链接无效"
                                SubscriptionGroupCreateResult.FETCH_FAILED ->
                                    "订阅链接获取失败，请检查地址和网络"
                            }
                            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                            onComplete(
                                result == SubscriptionGroupCreateResult.CREATED ||
                                    result == SubscriptionGroupCreateResult.MULTIPLE_CREATED ||
                                    result == SubscriptionGroupCreateResult.PARTIAL_CREATED
                            )
                        }
                    }
                val updateSubscriptionGroup: (
                    String,
                    String,
                    String?,
                    PersonalSourceUserAgentMode,
                    String?,
                    (Boolean) -> Unit
                ) -> Unit =
                    { groupId, name, input, userAgentMode, customUserAgent, onComplete ->
                        client.subscriptions.updateSubscriptionGroup(
                            groupId,
                            name,
                            input,
                            userAgentMode,
                            customUserAgent
                        ) { result, importedCount ->
                            val message = when (result) {
                                SubscriptionGroupEditResult.UPDATED ->
                                    if (importedCount > 0) {
                                        "订阅组已更新，导入${importedCount}个节点"
                                    } else {
                                        "订阅组已更新"
                                    }
                                SubscriptionGroupEditResult.INVALID ->
                                    "未找到可导入节点或链接无效"
                                SubscriptionGroupEditResult.FETCH_FAILED ->
                                    "订阅链接获取失败，请检查地址和网络"
                                SubscriptionGroupEditResult.NOT_FOUND ->
                                    "订阅组不存在"
                            }
                            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                            onComplete(
                                result == SubscriptionGroupEditResult.UPDATED
                            )
                        }
                    }
                val deleteSubscriptionGroup: (String, (Boolean) -> Unit) -> Unit =
                    { groupId, onComplete ->
                        client.subscriptions.deleteSubscriptionGroup(groupId) { success ->
                            if (!success) {
                                Toast.makeText(
                                    activity,
                                    "订阅组不存在",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    activity,
                                    "订阅组已删除",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            onComplete(success)
                        }
                    }
                // 完成启动认证后再创建主导航，未登录时单独显示账号界面。
                if (startupAccountAuthenticated) NavHost(
                    navController = navController,
                    startDestination = AppRoute.MAIN,
                    enterTransition = {
                        fadeIn(
                            animationSpec = tween(durationMillis = 160, delayMillis = 30)
                        ) + slideInHorizontally(
                            animationSpec = tween(
                                durationMillis = 240,
                                easing = FastOutSlowInEasing
                            ),
                            initialOffsetX = { width -> width / 12 }
                        )
                    },
                    exitTransition = {
                        fadeOut(animationSpec = tween(durationMillis = 140))
                    },
                    popEnterTransition = {
                        fadeIn(
                            animationSpec = tween(durationMillis = 160, delayMillis = 30)
                        ) + slideInHorizontally(
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = FastOutSlowInEasing
                            ),
                            initialOffsetX = { width -> -width / 12 }
                        )
                    },
                    popExitTransition = {
                        fadeOut(animationSpec = tween(durationMillis = 140)) +
                            slideOutHorizontally(
                                animationSpec = tween(
                                    durationMillis = 220,
                                    easing = FastOutSlowInEasing
                                ),
                                targetOffsetX = { width -> width / 12 }
                            )
                    }
                ) {
                    composable(
                        route = AppRoute.MAIN,
                        popEnterTransition = {
                            fadeIn(
                                animationSpec = tween(
                                    durationMillis = 220,
                                    easing = FastOutSlowInEasing
                                )
                            )
                        }
                    ) {
                        var selectedDestination by rememberSaveable {
                            mutableStateOf(HomeDestination.HOME)
                        }
                        val tabReselectEvents = remember {
                            MutableSharedFlow<HomeDestination>(extraBufferCapacity = 1)
                        }
                        val selectedTabReselectEvents = remember(selectedDestination) {
                            tabReselectEvents
                                .filter { it == selectedDestination }
                                .map { Unit }
                        }
                        val destinationStateHolder = rememberSaveableStateHolder()
                        var selectedGroupDetailRequest by remember {
                            mutableStateOf<NodeGroupingDetailRequest?>(null)
                        }
                        val connectionFeedback by client.connection.feedback.collectAsStateWithLifecycle()
                        val connectionSnackbar = remember { SnackbarHostState() }
                        LaunchedEffect(connectionFeedback) {
                            val feedback = connectionFeedback ?: return@LaunchedEffect
                            val action = when (feedback.problem) {
                                ConnectionProblem.NO_NODES -> "订阅管理"
                                ConnectionProblem.CANCELLED -> null
                                else -> "重试"
                            }
                            val result = connectionSnackbar.showSnackbar(
                                message = feedback.problem.message,
                                actionLabel = action,
                                duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                if (feedback.problem == ConnectionProblem.NO_NODES) {
                                    selectedGroupDetailRequest = null
                                    selectedDestination = HomeDestination.SUBSCRIPTION_GROUPING
                                } else {
                                    client.connection.retryConnection(feedback)
                                }
                            }
                            client.connection.dismissFeedback(feedback)
                        }
                        var navigationModalVisible by remember { mutableStateOf(false) }
                        val onBottomNavigationDestinationSelected:
                            (HomeDestination) -> Unit = { destination ->
                                // 浏览分组页面不改写用户实际选中的节点组。
                                selectedDestination = destination
                            }
                        HomeNavigationLayout(
                            selectedDestination = selectedDestination,
                            onDestinationSelected = onBottomNavigationDestinationSelected,
                            liquidGlassEnabled = skinSettings.liquidGlassEnabled,
                            navigationModalVisible = navigationModalVisible,
                            tabReselectFlow = tabReselectEvents
                        ) {
                            destinationStateHolder.SaveableStateProvider(
                                key = selectedDestination.name
                            ) {
                                when (selectedDestination) {
                                    HomeDestination.HOME -> MainScreen(
                                        viewModel = home,
                                        onOpenNetworkSettings = {
                                            navigateTo(AppRoute.NETWORK_SETTINGS)
                                        },
                                        onOpenDnsSettings = {
                                            navigateTo(AppRoute.DNS_SETTINGS)
                                        },
                                        onOpenCoreSettings = {
                                            navigateTo(AppRoute.CORE_SETTINGS)
                                        },
                                        onOpenRoutingAssets = {
                                            navigateTo(AppRoute.ROUTING_ASSETS)
                                        },
                                        onOpenRegionLookupSettings = {
                                            navigateTo(AppRoute.REGION_LOOKUP_SETTINGS)
                                        },
                                        onOpenSplitRoutingSettings = {
                                            navigateTo(AppRoute.SPLIT_ROUTING_SETTINGS)
                                        },
                                        onOpenLanSharing = {
                                            navigateTo(AppRoute.LAN_SHARING)
                                        },
                                        onOpenFailoverSettings = {
                                            navigateTo(AppRoute.FAILOVER_SETTINGS)
                                        },
                                        onOpenNodeTests = {
                                            navigateTo(AppRoute.SPEED_TEST_SETTINGS)
                                        },
                                        onOpenAppearanceSettings = { navigateTo(AppRoute.SKIN) },
                                        onOpenCurrentGroupDetails = { groupKey, groupName ->
                                            if (groupKey == null) {
                                                selectedGroupDetailRequest = null
                                                selectedDestination = HomeDestination.SUBSCRIPTION_GROUPING
                                            } else {
                                                selectedGroupDetailRequest = NodeGroupingDetailRequest(
                                                    groupKey = groupKey,
                                                    groupName = groupName
                                                )
                                                selectedDestination = when (groupKey) {
                                                    is NodeGroupKey.Country -> HomeDestination.NODE_GROUPING
                                                    is NodeGroupKey.Subscription,
                                                    is NodeGroupKey.Imported -> HomeDestination.SUBSCRIPTION_GROUPING
                                                }
                                            }
                                        },
                                        bottomNavigationDestination =
                                            selectedDestination,
                                        onBottomNavigationDestinationSelected =
                                            onBottomNavigationDestinationSelected,
                                        onNavigationModalVisibilityChanged = {
                                            navigationModalVisible = it
                                        }
                                    )

                                    HomeDestination.NODE_GROUPING,
                                    HomeDestination.SUBSCRIPTION_GROUPING -> {
                                        val groupingMode =
                                            if (selectedDestination == HomeDestination.NODE_GROUPING) {
                                                NodeGroupingMode.REGION
                                            } else {
                                                NodeGroupingMode.WAREHOUSE
                                            }
                                        NodeGroupingDestination(
                                            groupingMode = groupingMode,
                                            screenState = grouping,
                                            reselectEvents = selectedTabReselectEvents,
                                            onCountrySelected = { countryCode ->
                                                client.nodes.selectNodeGroup(NodeGroupKey.Country(countryCode))
                                            },
                                            onNodeSelected = { node, group ->
                                                selectedDestination = HomeDestination.HOME
                                                client.connection.selectAndConnectNode(node, group)
                                            },
                                            onCreateSubscriptionGroup = { input, onComplete ->
                                                createSubscriptionGroup(input, onComplete)
                                            },
                                            onUpdateSubscriptionGroup = {
                                                    groupId,
                                                    name,
                                                    input,
                                                    userAgentMode,
                                                    customUserAgent,
                                                    onComplete ->
                                                updateSubscriptionGroup(
                                                    groupId,
                                                    name,
                                                    input,
                                                    userAgentMode,
                                                    customUserAgent,
                                                    onComplete
                                                )
                                            },
                                            onDeleteSubscriptionGroup = { groupId, onComplete ->
                                                deleteSubscriptionGroup(groupId, onComplete)
                                            },
                                            onScanQrCode = {
                                                navigateTo(AppRoute.QR_SCANNER)
                                            },
                                            scannedSubscriptionText = scannedSubscriptionText,
                                            onScannedSubscriptionTextConsumed = {
                                                scannedSubscriptionText = null
                                            },
                                            onBack = {
                                                selectedDestination = HomeDestination.HOME
                                            },
                                            bottomContentPadding =
                                                16.dp + LocalHomeNavigationContentBottomPadding.current,
                                            detailRequest = selectedGroupDetailRequest,
                                            onDetailRequestConsumed = { request ->
                                                if (selectedGroupDetailRequest == request) {
                                                    selectedGroupDetailRequest = null
                                                }
                                            }
                                        )
                                    }

                                    HomeDestination.NAVIGATION -> {
                                        // 将旧版保存的目标页面 ID 重定向到首页。
                                        selectedDestination = HomeDestination.HOME
                                    }

                                    HomeDestination.MY -> {
                                        // “我的”总览直接作为底部标签页内容展示。
                                        AccountSettingsScreen(
                                            session = client.account,
                                            notificationCenter = client.notifications,
                                            updateBackendUrl = client.settings::updateBackendUrl,
                                            backendSettingsFlow = client.subscriptions.backendSettings,
                                            refreshNodes = { onResult -> client.subscriptions.refreshNodes(onResult = onResult) },
                                            onBack = {
                                                selectedDestination = HomeDestination.HOME
                                            },
                                            onAccountDeleted = { activity.finishAndRemoveTask() },
                                            page = AccountSettingsPage.OVERVIEW,
                                            bottomContentPadding =
                                                LocalHomeNavigationContentBottomPadding.current,
                                            reselectEvents = selectedTabReselectEvents,
                                            onOpenPage = { page ->
                                                navigateTo(AppRoute.accountSettingsDetail(page.routeKey))
                                            }
                                        )
                                    }
                                }
                            }
                            SnackbarHost(
                                hostState = connectionSnackbar,
                                modifier = Modifier.fillMaxSize()
                                    .padding(bottom = LocalHomeNavigationContentBottomPadding.current)
                                    .wrapContentSize(Alignment.BottomCenter)
                            )
                        }
                    }

                    composable(AppRoute.QR_SCANNER) {
                        QrScannerScreen(
                            onBack = {
                                routingAssetQrScanTarget = false
                                navController.popBackStack()
                            },
                            onQrCodeScanned = { text, onComplete ->
                                if (routingAssetQrScanTarget) {
                                    scannedRoutingAssetUrl = text
                                } else {
                                    scannedSubscriptionText = text
                                }
                                routingAssetQrScanTarget = false
                                onComplete(true)
                                navController.popBackStack()
                            }
                        )
                    }

                    composable(AppRoute.NETWORK_SETTINGS) {
                        NetworkSettingsScreen(
                            serviceRequestTimeoutFlow = client.settings.serviceRequestTimeoutMs,
                            onServiceRequestTimeoutChanged = client.settings::setServiceRequestTimeoutMs,
                            ipFamilySettingsFlow = client.routing.ipFamilySettings,
                            onIpFamilyEnabled = client.routing::setIpFamilyEnabled,
                            onPreferredIpFamilyChanged = client.routing::setPreferredIpFamily,
                            hysteriaBandwidthContent = {
                                HysteriaBandwidthSettingsContent(
                                    enabledFlow = client.connection.hysteriaBandwidthEnabled,
                                    uploadMbpsFlow = client.connection.hysteriaUpMbps,
                                    downloadMbpsFlow = client.connection.hysteriaDownMbps,
                                    isAdaptingFlow = client.connection.isHysteriaBandwidthAdapting,
                                    onEnabledChange = client.connection::setHysteriaBandwidthEnabled,
                                    onUploadMbpsChange = client.connection::setHysteriaUpMbps,
                                    onDownloadMbpsChange = client.connection::setHysteriaDownMbps,
                                    onAdapt = client.connection::adaptHysteriaBandwidth
                                )
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.DNS_SETTINGS) {
                        DnsSettingsScreen(
                            routing = client.routing,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.CORE_SETTINGS) {
                        CoreSettingsScreen(
                            coreSettingsFlow = client.connection.protocolCoreSettings,
                            onCoreChanged = client.connection::setProtocolCore,
                            vpnInboundContent = {
                                VpnInboundSettingsContent(
                                    settingsFlow = client.connection.vpnInboundSettings,
                                    vpnStateFlow = client.connection.vpnState,
                                    onModeSelected = client.connection::setVpnInboundMode
                                )
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.REGION_LOOKUP_SETTINGS) {
                        RegionLookupSettingsScreen(
                            lookupMethodsFlow = client.locations.regionLookupMethods,
                            onLookupMethodsChanged = client.locations::setRegionLookupMethods,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.SPLIT_ROUTING_SETTINGS) {
                        SplitRoutingSettingsScreen(
                            onBack = { navController.popBackStack() },
                            onOpenPerAppInbound = { mode ->
                                navigateTo(AppRoute.perAppInbound(mode.name))
                            },
                            onOpenRoutingRules = { mode ->
                                navigateTo(AppRoute.coreRouting(mode.name))
                            }
                        )
                    }

                    composable(AppRoute.LAN_SHARING) {
                        LanSharingScreen(
                            connection = client.connection,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.FAILOVER_SETTINGS) {
                        FailoverSettingsScreen(
                            connection = client.connection,
                            nodes = client.nodes,
                            userSubscriptionGroups = client.subscriptions.userSubscriptionGroups,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.CORE_ROUTING) { backStackEntry ->
                        val mode = backStackEntry.arguments?.getString("mode")
                            ?.let { runCatching { ProxyMode.valueOf(it) }.getOrNull() }
                            ?: ProxyMode.SMART
                        CoreRoutingScreen(
                            routing = client.routing,
                            mode = mode,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.ROUTING_ASSETS) {
                        RoutingAssetsScreen(
                            viewModel = viewModel<RoutingAssetsViewModel>().controller,
                            onBack = { navController.popBackStack() },
                            onScanQrCode = {
                                routingAssetQrScanTarget = true
                                navigateTo(AppRoute.QR_SCANNER)
                            },
                            scannedAssetUrl = scannedRoutingAssetUrl,
                            onScannedAssetUrlConsumed = {
                                scannedRoutingAssetUrl = null
                            }
                        )
                    }

                    composable(AppRoute.PER_APP_INBOUND) { backStackEntry ->
                        val mode = backStackEntry.arguments?.getString("mode")
                            ?.let { runCatching { ProxyMode.valueOf(it) }.getOrNull() }
                            ?: ProxyMode.SMART
                        PerAppInboundScreen(
                            viewModel = viewModel<PerAppInboundViewModel> { client.createPerAppInboundViewModel() }.controller,
                            mode = mode,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.SPEED_TEST_SETTINGS) {
                        SpeedTestSettingsScreen(
                            homeSettingsFlow = client.nodeTests.homeSpeedTestSettings,
                            manualSettingsFlow = client.nodeTests.groupManualSpeedTestSettings,
                            ipAddressSettingsFlow = client.homeSettings.ipAddressTestSettings,
                            onHomeSettingsChanged = client.nodeTests::setHomeSpeedTestSettings,
                            onManualSettingsChanged = client.nodeTests::setGroupManualSpeedTestSettings,
                            onIpAddressSettingsChanged = client.homeSettings::setIpAddressTestSettings,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.ACCOUNT_SETTINGS_DETAIL) { backStackEntry ->
                        val pageKey = backStackEntry.arguments?.getString("page")
                        val page = if (pageKey == "client") {
                            AccountSettingsPage.DEVICES
                        } else {
                            AccountSettingsPage.values()
                                .firstOrNull { it.routeKey == pageKey }
                                ?: AccountSettingsPage.ACCOUNT_INFO
                        }
                        AccountSettingsScreen(
                            session = client.account,
                            notificationCenter = client.notifications,
                            updateBackendUrl = client.settings::updateBackendUrl,
                            backendSettingsFlow = client.subscriptions.backendSettings,
                            refreshNodes = { onResult -> client.subscriptions.refreshNodes(onResult = onResult) },
                            onBack = { navController.popBackStack() },
                            onAccountDeleted = { activity.finishAndRemoveTask() },
                            page = page,
                            onOpenPage = { selectedPage ->
                                navigateTo(AppRoute.accountSettingsDetail(selectedPage.routeKey))
                            },
                            onOpenDevice = { deviceId ->
                                navigateTo(AppRoute.accountDeviceDetail(deviceId))
                            }
                        )
                    }

                    composable(AppRoute.ACCOUNT_DEVICE_DETAIL) { backStackEntry ->
                        val selectedDeviceId = backStackEntry.arguments?.getString("deviceId")?.toLongOrNull()
                        AccountSettingsScreen(
                            session = client.account,
                            notificationCenter = client.notifications,
                            updateBackendUrl = client.settings::updateBackendUrl,
                            backendSettingsFlow = client.subscriptions.backendSettings,
                            refreshNodes = { onResult -> client.subscriptions.refreshNodes(onResult = onResult) },
                            onBack = { navController.popBackStack() },
                            onAccountDeleted = { activity.finishAndRemoveTask() },
                            page = AccountSettingsPage.DEVICE_INFO,
                            selectedDeviceId = selectedDeviceId
                        )
                    }

                    composable(AppRoute.SKIN) {
                        SkinSettingsScreen(
                            skinSettingsFlow = client.settings.skinSettings,
                            homeModuleSettingsFlow = client.homeSettings.homeModuleSettings,
                            onUpdateSkinSettings = client.settings::updateSkinSettings,
                            onHomeModuleSettingsChanged = client.homeSettings::setHomeModuleSettings,
                            onBack = { navController.popBackStack() }
                        )
                    }

                } else {
                    StartupAccountScreen(
                        backendSettings = registrationSettings,
                        isBusy = isStartupAccountActionInProgress,
                        message = accountMessage,
                        onLogin = client.account::loginAtStartup,
                        onRegister = client.account::registerAtStartup,
                        onOfflineUse = client.account::continueOfflineAtStartup,
                        loginChallenge = loginChallenge,
                        onCompleteLoginDeviceSelection = client.account::completeLoginDeviceSelection,
                        onCancelLoginDeviceChallenge = client.account::cancelLoginDeviceChallenge
                    )
                }
        }
    }
}
