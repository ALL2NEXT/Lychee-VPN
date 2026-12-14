package io.github.all2next.vpn.modules.home.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.NodeGroupKey

import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay
import kotlin.math.abs

private data class HomeDrawerSnapshot(
    val currentValue: DrawerValue,
    val targetValue: DrawerValue,
    val isAnimationRunning: Boolean,
    val offset: Float
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MainScreen(
    viewModel: HomeViewModel,
    onOpenNetworkSettings: () -> Unit = {},
    onOpenDnsSettings: () -> Unit = {},
    onOpenCoreSettings: () -> Unit = {},
    onOpenRoutingAssets: () -> Unit = {},
    onOpenRegionLookupSettings: () -> Unit = {},
    onOpenSplitRoutingSettings: () -> Unit = {},
    onOpenLanSharing: () -> Unit = {},
    onOpenFailoverSettings: () -> Unit = {},
    onOpenNodeTests: () -> Unit = {},
    onOpenAppearanceSettings: () -> Unit = {},
    onOpenCurrentGroupDetails: (NodeGroupKey?, String) -> Unit = { _, _ -> },
    bottomNavigationDestination: HomeDestination,
    onBottomNavigationDestinationSelected: (HomeDestination) -> Unit,
    onNavigationModalVisibilityChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val homeScrollState = rememberScrollState()
    val reselectFlow = LocalHomeTabReselectFlow.current
    LaunchedEffect(reselectFlow) {
        reselectFlow.collect { destination ->
            if (destination == HomeDestination.HOME) {
                homeScrollState.animateScrollTo(0)
            }
        }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val latestOnNavigationModalVisibilityChanged by
        rememberUpdatedState(onNavigationModalVisibilityChanged)
    val drawerAnimationSpec = remember {
        tween<Float>(durationMillis = 250, easing = FastOutSlowInEasing)
    }

    LaunchedEffect(drawerState) {
        var closedDrawerOffset: Float? = null
        snapshotFlow {
            HomeDrawerSnapshot(
                currentValue = drawerState.currentValue,
                targetValue = drawerState.targetValue,
                isAnimationRunning = drawerState.isAnimationRunning,
                offset = drawerState.currentOffset
            )
        }.collect { state ->
            val drawerSettledClosed = state.currentValue == DrawerValue.Closed &&
                state.targetValue == DrawerValue.Closed && !state.isAnimationRunning
            if (drawerSettledClosed && state.offset.isFinite()) {
                closedDrawerOffset = state.offset
            }
            val drawerOffsetChanged = closedDrawerOffset?.let { closedOffset ->
                state.offset.isFinite() && abs(state.offset - closedOffset) > 1f
            } == true
            latestOnNavigationModalVisibilityChanged(
                state.currentValue != DrawerValue.Closed ||
                    state.targetValue != DrawerValue.Closed ||
                    state.isAnimationRunning ||
                    drawerOffsetChanged
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose { latestOnNavigationModalVisibilityChanged(false) }
    }

    fun closeDrawerThen(action: () -> Unit) {
        scope.launch {
            drawerState.animateTo(DrawerValue.Closed, drawerAnimationSpec)
            action()
        }
    }

    val proxyMode by viewModel.proxyMode.collectAsStateWithLifecycle()
    val lanInbound by viewModel.lanInboundSettings.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stackCards = windowWidth < 340.dp || density.fontScale > 1.3f
    var vpnState by rememberConnectionButtonState(viewModel.vpnState)
    val ipAddressTestSettings by viewModel.ipAddressTestSettings.collectAsStateWithLifecycle()
    val homeModuleSettings by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
    val currentNode by viewModel.currentNode.collectAsStateWithLifecycle()
    val selectedNodeGroupId by viewModel.selectedNodeGroupId.collectAsStateWithLifecycle()
    val subscriptionGroups by viewModel.subscriptionGroups.collectAsStateWithLifecycle()
    val countryOptions by viewModel.countryOptions.collectAsStateWithLifecycle()
    val userSubscriptionGroups by viewModel.userSubscriptionGroups.collectAsStateWithLifecycle()
    val skin by viewModel.skinSettings.collectAsStateWithLifecycle()
    val stages = skin.homeTestDisplayStages
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    val showIp = homeModuleSettings.showIpAddressTest &&
        (ipAddressTestSettings.ipv4Enabled || ipAddressTestSettings.ipv6Enabled)
    val isAutoSelecting by viewModel.isAutoSelecting.collectAsStateWithLifecycle()
    val selectionMessage by viewModel.selectionMessage.collectAsStateWithLifecycle()
    LaunchedEffect(selectionMessage) {
        selectionMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearSelectionMessage()
        }
    }

    val selectedGroup = NodeGroupKey.parse(selectedNodeGroupId)
    val selectedGroupName = when (selectedGroup) {
        is NodeGroupKey.Subscription -> subscriptionGroups
            .firstOrNull { it.sourceId == selectedGroup.sourceId }
            ?.name ?: "未知官方源"
        is NodeGroupKey.Country -> countryOptions
            .firstOrNull { it.code.equals(selectedGroup.countryCode, ignoreCase = true) }
            ?.name ?: selectedGroup.countryCode
        is NodeGroupKey.Imported -> userSubscriptionGroups
            .firstOrNull { it.id == NodeGroupKey.Imported(selectedGroup.groupId).value }
            ?.name ?: "未知仓库源"
        null -> "未选择"
    }
    val selectedGroupType = when (selectedGroup) {
        is NodeGroupKey.Subscription -> "官方源"
        is NodeGroupKey.Imported -> "私人源"
        is NodeGroupKey.Country -> "地区组"
        null -> null
    }
    // 移动网络提醒
    val cellularWarning by viewModel.cellularWarning.collectAsStateWithLifecycle()
    LaunchedEffect(cellularWarning) {
        cellularWarning?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.clearCellularWarning()
        }
    }

    // Drawer
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerShape = RectangleShape,
                drawerContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                windowInsets = WindowInsets(0, 0, 0, 0)
            ) {
                DrawerContent(
                    onOpenNetworkSettings = { closeDrawerThen(onOpenNetworkSettings) },
                    onOpenDnsSettings = { closeDrawerThen(onOpenDnsSettings) },
                    onOpenCoreSettings = { closeDrawerThen(onOpenCoreSettings) },
                    onOpenRoutingAssets = { closeDrawerThen(onOpenRoutingAssets) },
                    onOpenRegionLookupSettings = {
                        closeDrawerThen(onOpenRegionLookupSettings)
                    },
                    onOpenSplitRoutingSettings = { closeDrawerThen(onOpenSplitRoutingSettings) },
                    onOpenLanSharing = { closeDrawerThen(onOpenLanSharing) },
                    onOpenFailoverSettings = { closeDrawerThen(onOpenFailoverSettings) },
                    onOpenNodeTests = { closeDrawerThen(onOpenNodeTests) },
                    onOpenAppearanceSettings = { closeDrawerThen(onOpenAppearanceSettings) }
                )
            }
        },
        gesturesEnabled = true
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    modifier = Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                latestOnNavigationModalVisibilityChanged(true)
                                scope.launch {
                                    drawerState.animateTo(DrawerValue.Open, drawerAnimationSpec)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = "打开设置菜单",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenNodeTests) {
                            Icon(Icons.Outlined.Settings, contentDescription = "测试设置")
                        }
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MonetThemeOverlay.screenBackground
                    )
                )
            },
            containerColor = MonetThemeOverlay.screenBackground
        ) { paddingValues ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(paddingValues)) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(homeScrollState)
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 12.dp)
                        .padding(bottom = LocalHomeNavigationContentBottomPadding.current + 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HomeTestsCard(
                        viewModel = viewModel,
                        displayStages = stages,
                        stacked = stackCards,
                        showExit = showIp,
                        showEntry = homeModuleSettings.showEntryTest,
                        vpnState = vpnState,
                        running = running,
                        autoSelecting = isAutoSelecting
                    )
                    Spacer(Modifier.weight(1f))
                    HomeProxyModeControls(
                        proxyMode, lanInbound, stackCards,
                        viewModel::setProxyMode, viewModel::setLanInboundProxyMode
                    )
                    HomeSelectionCard(
                        stacked = stackCards,
                        name = selectedGroupName,
                        groupType = selectedGroupType,
                        node = currentNode,
                        vpnState = vpnState,
                        autoSelecting = isAutoSelecting,
                        running = running,
                        onPreferred = viewModel::connectPreferred,
                        onDirect = {
                            viewModel.connectDirect()
                            vpnState = viewModel.vpnState.value
                        },
                        onCancelSelection = viewModel::cancelAutoSelection,
                        onCancelConnection = {
                            viewModel.cancelConnection()
                            vpnState = viewModel.vpnState.value
                        },
                        onDisconnect = {
                            viewModel.disconnect()
                            vpnState = viewModel.vpnState.value
                        },
                        onGroupSwitchClick = {
                            onBottomNavigationDestinationSelected(
                                if (selectedGroup is NodeGroupKey.Country) {
                                    HomeDestination.NODE_GROUPING
                                } else {
                                    HomeDestination.SUBSCRIPTION_GROUPING
                                }
                            )
                        },
                        onNodeClick = {
                            onOpenCurrentGroupDetails(selectedGroup, selectedGroupName)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeProxyModeControls(
    mode: ProxyMode,
    lan: LanInboundSettings,
    stacked: Boolean,
    onModeChange: (ProxyMode) -> Unit,
    onLanModeChange: (ProxyMode) -> Unit
) {
    if (stacked || !lan.enabled) {
        HomeProxyModeToggle(mode, onModeChange, false, Modifier.fillMaxWidth())
        if (lan.enabled) HomeProxyModeToggle(lan.proxyMode, onLanModeChange, true, Modifier.fillMaxWidth())
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeProxyModeToggle(mode, onModeChange, false, Modifier.weight(1f))
            HomeProxyModeToggle(lan.proxyMode, onLanModeChange, true, Modifier.weight(1f))
        }
    }
}

@Composable
private fun HomeProxyModeToggle(mode: ProxyMode, onModeChange: (ProxyMode) -> Unit, lan: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = colors.primaryContainer.copy(alpha = 0.65f)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (lan) Icons.Outlined.Router else Icons.Outlined.Smartphone, null, Modifier.size(17.dp), tint = colors.primary)
                Text(if (lan) "局域网代理" else "本机代理", style = MaterialTheme.typography.labelLarge)
            }
            ProxyModeToggle(
                isGlobalMode = mode == ProxyMode.GLOBAL,
                onModeChange = { isGlobal ->
                    val next = if (isGlobal) ProxyMode.GLOBAL else ProxyMode.SMART
                    if (next != mode) onModeChange(next)
                }
            )
        }
    }
}
