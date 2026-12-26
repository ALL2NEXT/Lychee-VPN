package io.github.all2next.vpn.modules.home.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collect
import io.github.all2next.vpn.shared.ui.MainTabTitleStyle
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey

import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MainScreen(
    viewModel: HomeViewModel,
    onOpenCurrentGroupDetails: (NodeGroupKey?, String, Node?) -> Unit = { _, _, _ -> },
    bottomNavigationDestination: HomeDestination,
    onBottomNavigationDestinationSelected: (HomeDestination) -> Unit
) {
    val context = LocalContext.current
    val homeScrollState = rememberScrollState()
    val reselectFlow = LocalHomeTabReselectFlow.current
    LaunchedEffect(reselectFlow) {
        reselectFlow.collect { destination ->
            if (destination == HomeDestination.HOME) {
                homeScrollState.animateScrollTo(0)
            }
        }
    }
    val proxyMode by viewModel.proxyMode.collectAsStateWithLifecycle()
    val lanInbound by viewModel.lanInboundSettings.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val stackCards = windowWidth < 340.dp || density.fontScale > 1.3f
    var vpnState by rememberConnectionButtonState(viewModel.vpnState)
    val homeModuleSettings by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
    val currentNode by viewModel.currentNode.collectAsStateWithLifecycle()
    val selectedNodeGroupId by viewModel.selectedNodeGroupId.collectAsStateWithLifecycle()
    val subscriptionGroups by viewModel.subscriptionGroups.collectAsStateWithLifecycle()
    val countryOptions by viewModel.countryOptions.collectAsStateWithLifecycle()
    val userSubscriptionGroups by viewModel.userSubscriptionGroups.collectAsStateWithLifecycle()
    val skin by viewModel.skinSettings.collectAsStateWithLifecycle()
    val stages = skin.homeTestDisplayStages
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    val showIp = homeModuleSettings.showIpAddressTest
    val isAutoSelecting by viewModel.isAutoSelecting.collectAsStateWithLifecycle()
    val selectionMessage by viewModel.selectionMessage.collectAsStateWithLifecycle()
    LaunchedEffect(selectionMessage) {
        selectionMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearSelectionMessage()
        }
    }

    val runtime by viewModel.policyRuntime.collectAsStateWithLifecycle()
    val policy by viewModel.policySettings.collectAsStateWithLifecycle()
    val available by viewModel.policyPool.collectAsStateWithLifecycle()
    val pool = runtime?.pool ?: available
    val choices = runtime?.selectors ?: pool.defaults(policy.saved)
    val selectedGroup = NodeGroupKey.parse(selectedNodeGroupId)
    val usePolicy = runtime != null || policy.saved.isNotEmpty() ||
        (selectedGroup == null && pool.groups.isNotEmpty())
    val policyName = if (runtime?.reachable == false) "等待内核状态" else {
        var tag = choices["proxy"]
        while (tag != null && choices[tag] in pool.groups) tag = choices[tag]
        pool.groups[tag]?.title ?: pool.nodes[tag]?.getDisplayName() ?: "全局自动选择"
    }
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
        is NodeGroupKey.Country -> "策略组"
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

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility),
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Text(
                        text = "首页",
                        style = LocalTextStyle.current.merge(MainTabTitleStyle),
                        color = MaterialTheme.colorScheme.onSurface,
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
                    name = if (usePolicy) policyName else selectedGroupName,
                    groupType = if (usePolicy) "策略组" else selectedGroupType,
                    policy = usePolicy,
                    node = currentNode,
                    vpnState = vpnState,
                    autoSelecting = isAutoSelecting,
                    running = running,
                    onPreferred = if (usePolicy) viewModel::connectPolicy else viewModel::connectPreferred,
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
                            if (usePolicy || selectedGroup is NodeGroupKey.Country) {
                                HomeDestination.NODE_GROUPING
                            } else {
                                HomeDestination.SUBSCRIPTION_GROUPING
                            }
                        )
                    },
                    onNodeClick = {
                        if (usePolicy) onBottomNavigationDestinationSelected(HomeDestination.NODE_GROUPING)
                        else onOpenCurrentGroupDetails(selectedGroup, selectedGroupName, currentNode)
                    },
                )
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
