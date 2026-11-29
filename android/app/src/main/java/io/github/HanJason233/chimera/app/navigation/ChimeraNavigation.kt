package io.github.HanJason233.chimera.app.navigation

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.HanJason233.chimera.app.navigation.AppRoute
import io.github.HanJason233.chimera.core.platform.launcher.LauncherIdentityManager
import io.github.HanJason233.chimera.feature.account.ui.AccountSettingsPage
import io.github.HanJason233.chimera.feature.account.ui.AccountSettingsScreen
import io.github.HanJason233.chimera.feature.account.ui.StartupAccountScreen
import io.github.HanJason233.chimera.feature.home.MainViewModel
import io.github.HanJason233.chimera.feature.home.ui.HomeDestination
import io.github.HanJason233.chimera.feature.home.ui.HomeNavigationLayout
import io.github.HanJason233.chimera.feature.home.ui.MainScreen
import io.github.HanJason233.chimera.feature.node.grouping.data.SubscriptionGroupCreateResult
import io.github.HanJason233.chimera.feature.node.grouping.data.SubscriptionGroupEditResult
import io.github.HanJason233.chimera.feature.node.grouping.ui.NodeGroupingDestination
import io.github.HanJason233.chimera.feature.node.grouping.ui.NodeGroupingDetailRequest
import io.github.HanJason233.chimera.feature.node.location.ui.RegionLookupSettingsScreen
import io.github.HanJason233.chimera.feature.node.testing.ui.SpeedTestSettingsScreen
import io.github.HanJason233.chimera.feature.routing.assets.RoutingAssetsScreen
import io.github.HanJason233.chimera.feature.routing.assets.RoutingAssetsViewModel
import io.github.HanJason233.chimera.feature.routing.inbound.ui.PerAppInboundScreen
import io.github.HanJason233.chimera.feature.routing.inbound.ui.PerAppInboundViewModel
import io.github.HanJason233.chimera.feature.routing.ui.CoreRoutingScreen
import io.github.HanJason233.chimera.feature.routing.ui.DnsSettingsScreen
import io.github.HanJason233.chimera.feature.routing.ui.InboundOutboundScreen
import io.github.HanJason233.chimera.feature.routing.ui.SplitRoutingSettingsScreen
import io.github.HanJason233.chimera.feature.settings.ui.OtherConfigScreen
import io.github.HanJason233.chimera.feature.settings.ui.ProtocolCoreSettingsScreen
import io.github.HanJason233.chimera.feature.settings.ui.SkinSettingsScreen
import io.github.HanJason233.chimera.feature.subscription.importer.ui.QrScannerScreen
import io.github.HanJason233.chimera.shared.model.NodeGroupKey
import io.github.HanJason233.chimera.shared.model.NodeGroupingMode
import io.github.HanJason233.chimera.shared.model.PersonalSourceUserAgentMode
import io.github.HanJason233.chimera.shared.model.ProxyMode
import io.github.HanJason233.chimera.shared.ui.theme.ChimeraTheme
import io.github.HanJason233.chimera.shared.ui.theme.MonetThemeOverlay

@Composable
internal fun ChimeraNavigation(
    activity: ComponentActivity,
    requestVpnPermission: (() -> Unit) -> Unit
) {
    val viewModel: MainViewModel = viewModel()
    val skinSettings by viewModel.skinSettings.collectAsStateWithLifecycle()
    val backendSettings by viewModel.backendSettings.collectAsStateWithLifecycle()
    val startupAccountAuthenticated by
        viewModel.accountSession.startupAccountAuthenticated.collectAsStateWithLifecycle()
    val isStartupAccountActionInProgress by
        viewModel.accountSession.isStartupAccountActionInProgress.collectAsStateWithLifecycle()
    val accountMessage by viewModel.accountSession.accountMessage.collectAsStateWithLifecycle()
    LaunchedEffect(skinSettings.appIconPresetId) {
        LauncherIdentityManager.apply(
            activity,
            skinSettings.appIconPresetId
        )
    }
    ChimeraTheme(skinSettings = skinSettings) {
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
                        viewModel.createSubscriptionGroup(input) { result, importedCount, createdGroupCount, failedGroupCount ->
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
                        viewModel.updateSubscriptionGroup(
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
                        viewModel.deleteSubscriptionGroup(groupId) { success ->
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
                        val destinationStateHolder = rememberSaveableStateHolder()
                        var selectedGroupDetailRequest by remember {
                            mutableStateOf<NodeGroupingDetailRequest?>(null)
                        }
                        val onBottomNavigationDestinationSelected:
                            (HomeDestination) -> Unit = { destination ->
                                // 浏览分组页面不改写用户实际选中的节点组。
                                selectedDestination = destination
                            }
                        destinationStateHolder.SaveableStateProvider(
                            key = selectedDestination.name
                        ) {
                        when (selectedDestination) {
                            HomeDestination.HOME -> MainScreen(
                                viewModel = viewModel,
                                onStartVpn = { action ->
                                    requestVpnPermission(action)
                                },
                                onOpenOtherConfig = {
                                    navigateTo(AppRoute.OTHER_CONFIG)
                                },
                                onOpenDnsSettings = {
                                    navigateTo(AppRoute.DNS_SETTINGS)
                                },
                                onOpenProtocolCoreSettings = {
                                    navigateTo(AppRoute.PROTOCOL_CORE_SETTINGS)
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
                                onOpenInboundOutbound = {
                                    navigateTo(AppRoute.INBOUND_OUTBOUND)
                                },
                                onOpenSpeedTestSettings = {
                                    navigateTo(AppRoute.SPEED_TEST_SETTINGS)
                                },
                                onOpenSkin = { navigateTo(AppRoute.SKIN) },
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
                                navigationStyle = skinSettings.navigationStyle,
                                bottomNavigationDestination =
                                    selectedDestination,
                                onBottomNavigationDestinationSelected =
                                    onBottomNavigationDestinationSelected
                            )

                            HomeDestination.NODE_GROUPING,
                            HomeDestination.SUBSCRIPTION_GROUPING -> {
                                val groupingMode =
                                    if (selectedDestination == HomeDestination.NODE_GROUPING) {
                                        NodeGroupingMode.REGION
                                    } else {
                                        NodeGroupingMode.WAREHOUSE
                                    }
                                HomeNavigationLayout(
                                    selectedDestination = selectedDestination,
                                    onDestinationSelected =
                                        onBottomNavigationDestinationSelected,
                                    navigationStyle = skinSettings.navigationStyle
                                ) {
                                    NodeGroupingDestination(
                                        groupingMode = groupingMode,
                                        screenState = viewModel,
                                        onCountrySelected = { countryCode ->
                                            viewModel.selectCountry(countryCode)
                                        },
                                        onNodeSelected = { node, group ->
                                            selectedDestination = HomeDestination.HOME
                                            requestVpnPermission {
                                                viewModel.selectAndConnectNode(node, group)
                                            }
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
                                        bottomContentPadding = 16.dp,
                                        detailRequest = selectedGroupDetailRequest,
                                        onDetailRequestConsumed = { request ->
                                            if (selectedGroupDetailRequest == request) {
                                                selectedGroupDetailRequest = null
                                            }
                                        }
                                    )
                                }
                            }

                            HomeDestination.NAVIGATION -> {
                                // 将旧版保存的目标页面 ID 重定向到首页。
                                selectedDestination = HomeDestination.HOME
                            }

                            HomeDestination.MY ->
                                HomeNavigationLayout(
                                    selectedDestination = selectedDestination,
                                    onDestinationSelected =
                                        onBottomNavigationDestinationSelected,
                                    navigationStyle = skinSettings.navigationStyle
                                ) {
                                    // “我的”总览直接作为底部标签页内容展示。
                                    AccountSettingsScreen(
                                        session = viewModel.accountSession,
                                        backendSettingsFlow = viewModel.backendSettings,
                                        skinSettingsFlow = viewModel.skinSettings,
                                        refreshNodes = { viewModel.refreshNodes() },
                                        onBack = {
                                            selectedDestination = HomeDestination.HOME
                                        },
                                        onAccountDeleted = { activity.finishAndRemoveTask() },
                                        page = AccountSettingsPage.OVERVIEW,
                                        onOpenPage = { page ->
                                            navigateTo(AppRoute.accountSettingsDetail(page.routeKey))
                                        }
                                    )
                                }
                        }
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

                    composable(AppRoute.OTHER_CONFIG) {
                        OtherConfigScreen(
                            serviceRequestTimeoutFlow = viewModel.serviceRequestTimeoutMs,
                            onServiceRequestTimeoutChanged = viewModel::setServiceRequestTimeoutMs,
                            ipFamilySettingsFlow = viewModel.ipFamilySettings,
                            onIpFamilyEnabled = viewModel::setIpFamilyEnabled,
                            onPreferredIpFamilyChanged = viewModel::setPreferredIpFamily,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.DNS_SETTINGS) {
                        DnsSettingsScreen(
                            routing = viewModel.routing,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.PROTOCOL_CORE_SETTINGS) {
                        ProtocolCoreSettingsScreen(
                            coreSettingsFlow = viewModel.protocolCoreSettings,
                            onCoreChanged = viewModel::setProtocolCore,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.REGION_LOOKUP_SETTINGS) {
                        RegionLookupSettingsScreen(
                            lookupMethodsFlow = viewModel.regionLookupMethods,
                            onLookupMethodsChanged = viewModel::setRegionLookupMethods,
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

                    composable(AppRoute.INBOUND_OUTBOUND) {
                        InboundOutboundScreen(
                            screenState = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.CORE_ROUTING) { backStackEntry ->
                        val mode = backStackEntry.arguments?.getString("mode")
                            ?.let { runCatching { ProxyMode.valueOf(it) }.getOrNull() }
                            ?: ProxyMode.SMART
                        CoreRoutingScreen(
                            routing = viewModel.routing,
                            mode = mode,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.ROUTING_ASSETS) {
                        RoutingAssetsScreen(
                            viewModel = viewModel<RoutingAssetsViewModel>(),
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
                            viewModel = viewModel<PerAppInboundViewModel>(),
                            mode = mode,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.SPEED_TEST_SETTINGS) {
                        SpeedTestSettingsScreen(
                            homeSettingsFlow = viewModel.homeSpeedTestSettings,
                            manualSettingsFlow = viewModel.groupManualSpeedTestSettings,
                            ipAddressSettingsFlow = viewModel.ipAddressTestSettings,
                            onHomeSettingsChanged = viewModel::setHomeSpeedTestSettings,
                            onManualSettingsChanged = viewModel::setGroupManualSpeedTestSettings,
                            onIpAddressSettingsChanged = viewModel::setIpAddressTestSettings,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(AppRoute.ACCOUNT_SETTINGS_DETAIL) { backStackEntry ->
                        val pageKey = backStackEntry.arguments?.getString("page")
                        val page = AccountSettingsPage.values()
                            .firstOrNull { it.routeKey == pageKey }
                            ?: AccountSettingsPage.ACCOUNT_INFO
                        AccountSettingsScreen(
                            session = viewModel.accountSession,
                            backendSettingsFlow = viewModel.backendSettings,
                            skinSettingsFlow = viewModel.skinSettings,
                            refreshNodes = { viewModel.refreshNodes() },
                            onBack = { navController.popBackStack() },
                            onAccountDeleted = { activity.finishAndRemoveTask() },
                            page = page
                        )
                    }

                    composable(AppRoute.SKIN) {
                        SkinSettingsScreen(
                            skinSettingsFlow = viewModel.skinSettings,
                            homeModuleSettingsFlow = viewModel.homeModuleSettings,
                            onUpdateSkinSettings = viewModel::updateSkinSettings,
                            onHomeModuleSettingsChanged = viewModel::setHomeModuleSettings,
                            onBack = { navController.popBackStack() }
                        )
                    }

                } else {
                    StartupAccountScreen(
                        backendSettings = backendSettings,
                        isBusy = isStartupAccountActionInProgress,
                        message = accountMessage,
                        onLogin = viewModel.accountSession::loginAtStartup,
                        onRegister = viewModel.accountSession::registerAtStartup,
                        onOfflineUse = viewModel.accountSession::continueOfflineAtStartup
                    )
                }
        }
    }
}
