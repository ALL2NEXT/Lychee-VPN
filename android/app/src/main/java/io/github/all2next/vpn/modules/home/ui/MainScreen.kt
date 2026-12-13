package io.github.all2next.vpn.modules.home.ui

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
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
import io.github.all2next.vpn.shared.model.VpnState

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
    val stackLanControls = lanInbound.enabled && (windowWidth < 420.dp || density.fontScale > 1.2f)
    var vpnState by rememberConnectionButtonState(viewModel.vpnState)
    val ipAddressTestSettings by viewModel.ipAddressTestSettings.collectAsStateWithLifecycle()
    val homeModuleSettings by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
    val ipAddressDetectionState by viewModel.ipAddressDetectionState.collectAsStateWithLifecycle()
    val ipCountryCodes by viewModel.ipCountryCodes.collectAsStateWithLifecycle()
    val currentNode by viewModel.currentNode.collectAsStateWithLifecycle()
    val selectedNodeGroupId by viewModel.selectedNodeGroupId.collectAsStateWithLifecycle()
    val subscriptionGroups by viewModel.subscriptionGroups.collectAsStateWithLifecycle()
    val countryOptions by viewModel.countryOptions.collectAsStateWithLifecycle()
    val userSubscriptionGroups by viewModel.userSubscriptionGroups.collectAsStateWithLifecycle()
    val isTesting by viewModel.isTesting.collectAsStateWithLifecycle()
    val skin by viewModel.skinSettings.collectAsStateWithLifecycle()
    val stages = skin.homeTestDisplayStages
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    val showIp = homeModuleSettings.showIpAddressTest &&
        (ipAddressTestSettings.ipv4Enabled || ipAddressTestSettings.ipv6Enabled)
    val autoSelect by viewModel.autoSelect.collectAsStateWithLifecycle()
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
        null -> "选择分组"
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
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize().padding(paddingValues)
            ) {
                val buttonSize = minOf(maxWidth * 0.44f, maxHeight * 0.18f).coerceIn(144.dp, 184.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(homeScrollState)
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .padding(bottom = LocalHomeNavigationContentBottomPadding.current),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HomeProxyModeControls(
                                proxyMode, lanInbound, stackLanControls,
                                viewModel::setProxyMode, viewModel::setLanInboundProxyMode
                            )
                            if (!isAutoSelecting && (running || stages.isNotEmpty() || showIp)) {
                                TextButton(
                                    enabled = running || vpnState == VpnState.DISCONNECTED || vpnState == VpnState.CONNECTED,
                                    onClick = {
                                        if (running) viewModel.forceCancelAllTests()
                                        else viewModel.startCurrentNodeDataTest(stages, includeExit = showIp)
                                    }
                                ) {
                                    Text(if (running) "停止检测" else "全部检测")
                                }
                            }
                        }
                        if (showIp) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                HomeIpAddressTestCard(
                                    state = ipAddressDetectionState,
                                    settings = ipAddressTestSettings,
                                    countryCodes = ipCountryCodes,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                        HomeTestsCard(
                            viewModel = viewModel,
                            displayStages = stages,
                            showExit = showIp,
                            vpnState = vpnState,
                            running = running
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ConnectButton(
                            vpnState = vpnState,
                            maxButtonSize = buttonSize,
                            enabled = !isTesting && autoSelect != null,
                            isAutoSelecting = isAutoSelecting,
                            isTesting = isTesting,
                            onClick = {
                                when (vpnState) {
                                    VpnState.DISCONNECTED -> viewModel.connect()
                                    VpnState.CONNECTED -> viewModel.disconnect()
                                    else -> Unit
                                }
                                vpnState = viewModel.vpnState.value
                            },
                            showStatusLabel = false,
                            clickActionLabel = if (autoSelect == true) "优选并连接" else "连接当前线路"
                        )
                        if (isAutoSelecting) {
                            TextButton(onClick = viewModel::cancelAutoSelection) { Text("取消优选") }
                        } else if (vpnState == VpnState.PREPARING || vpnState == VpnState.CONNECTING) {
                            TextButton(onClick = {
                                viewModel.cancelConnection()
                                vpnState = viewModel.vpnState.value
                            }) { Text("取消连接") }
                        } else if (!isTesting && vpnState == VpnState.DISCONNECTED) {
                            Text(
                                if (autoSelect == true) "点击优选并连接" else "点击连接",
                                modifier = Modifier.padding(top = 4.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp)) {
                        HomeSelectionCard(
                            name = selectedGroupName,
                            groupType = selectedGroupType,
                            node = currentNode,
                            autoSelect = autoSelect == true,
                            canChangeMode = autoSelect != null && !isTesting && vpnState == VpnState.DISCONNECTED,
                            onAutoSelectChange = viewModel::setAutoSelect,
                            vpnState = vpnState,
                            showSelectedGroup = homeModuleSettings.showSelectedGroup,
                            showSelectedNode = homeModuleSettings.showSelectedNode,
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
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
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
    if (!lan.enabled) {
        HomeProxyModeToggle(mode, onModeChange)
    } else if (stacked) {
        Column(horizontalAlignment = Alignment.End) {
            HomeProxyModeToggle(mode, onModeChange, "本机")
            HomeProxyModeToggle(lan.proxyMode, onLanModeChange, "局域网")
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeProxyModeToggle(mode, onModeChange, "本机")
            HomeProxyModeToggle(lan.proxyMode, onLanModeChange, "局域网")
        }
    }
}

@Composable
private fun HomeProxyModeToggle(mode: ProxyMode, onModeChange: (ProxyMode) -> Unit, label: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ProxyModeToggle(
            isGlobalMode = mode == ProxyMode.GLOBAL,
            compact = label != null,
            onModeChange = { isGlobal ->
                val next = if (isGlobal) ProxyMode.GLOBAL else ProxyMode.SMART
                if (next != mode) onModeChange(next)
            }
        )
    }
}
