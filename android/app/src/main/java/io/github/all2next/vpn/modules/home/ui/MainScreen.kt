package io.github.all2next.vpn.modules.home.ui

import android.widget.Toast
import androidx.compose.ui.res.stringResource
import io.github.all2next.vpn.R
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
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.model.ProxyMode

import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MainScreen(
    viewModel: HomeViewModel,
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
    val stackCards = windowWidth < 440.dp || density.fontScale > 1.3f
    var vpnState by rememberConnectionButtonState(viewModel.vpnState)
    val homeModuleSettings by viewModel.homeModuleSettings.collectAsStateWithLifecycle()
    val currentNode by viewModel.currentNode.collectAsStateWithLifecycle()
    val connectedSince by viewModel.connectedSince.collectAsStateWithLifecycle()
    val currentIp by viewModel.currentIp.collectAsStateWithLifecycle()
    val skin by viewModel.skinSettings.collectAsStateWithLifecycle()
    val stages = skin.homeTestDisplayStages
    val running by viewModel.isNetworkTesting.collectAsStateWithLifecycle()
    val selectionMessage by viewModel.selectionMessage.collectAsStateWithLifecycle()
    LaunchedEffect(selectionMessage) {
        selectionMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.clearSelectionMessage()
        }
    }

    val runtime by viewModel.connectionRuntime.collectAsStateWithLifecycle()
    val available by viewModel.selectedConnectionPool.collectAsStateWithLifecycle()
    val pool = runtime?.pool?.takeIf { it.nodes.isNotEmpty() } ?: available
    val automatic = runtime?.automatic ?: pool.automatic
    val policyName = if (proxyMode == ProxyMode.DIRECT) stringResource(R.string.mode_direct) else if (runtime?.reachable == false) "等待内核状态" else {
        selectedConnectionGroupName(pool, runtime)
    }
    // 移动网络提醒
    val cellularWarning by viewModel.cellularWarning.collectAsStateWithLifecycle()
    LaunchedEffect(cellularWarning) {
        cellularWarning?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.clearCellularWarning()
        }
    }

    var showNodes by remember(pool.group, vpnState) { mutableStateOf(false) }
    if (showNodes) {
        val results by viewModel.nodeTestResults.collectAsStateWithLifecycle()
        HomeNodeSheet(
            pool = pool,
            runtime = runtime,
            results = results,
            testing = running,
            onTest = { viewModel.testGroupLatency(pool) },
            onDismiss = { showNodes = false },
            onSelect = { target ->
                showNodes = false
                viewModel.selectHomeTarget(target)
            }
        )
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
                HomeConnectionStatusCard(
                    vpnState = vpnState,
                    connectedSince = connectedSince,
                    ip = currentIp,
                    ipDetectionEnabled = homeModuleSettings.showIpAddressTest,
                    onPowerClick = {
                        viewModel.toggleConnection()
                        vpnState = viewModel.vpnState.value
                    },
                    canConnect = proxyMode == ProxyMode.DIRECT || pool.nodes.isNotEmpty() || currentNode != null,
                )
                HomeSelectionCard(
                    groupName = policyName,
                    automatic = automatic,
                    node = if (automatic) runtime?.exit() else currentNode,
                    onGroupClick = {
                        onBottomNavigationDestinationSelected(HomeDestination.NODE_GROUPING)
                    },
                    onNodeClick = {
                        when {
                            pool.group == null || pool.nodes.isEmpty() ->
                                Toast.makeText(context, "请先选择有可用节点的分组", Toast.LENGTH_SHORT).show()
                            vpnState == VpnState.DISCONNECTED ||
                                (vpnState == VpnState.CONNECTED && runtime?.reachable == true &&
                                    runtime?.pool?.group == pool.group) -> showNodes = true
                            else -> Toast.makeText(context, "请等待连接状态稳定后再选择", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                HomeTestsCard(
                    viewModel = viewModel,
                    displayStages = stages,
                    vpnState = vpnState,
                    running = running
                )
                Spacer(Modifier.weight(1f))
                HomeProxyModeControls(
                    proxyMode, lanInbound, stackCards,
                    viewModel::setProxyMode, viewModel::setLanInboundProxyMode
                )
                if (runtime?.pool?.nodes?.isEmpty() == true && lanInbound.enabled && lanInbound.proxyMode != ProxyMode.DIRECT) {
                    Text(stringResource(R.string.lan_no_nodes), style = MaterialTheme.typography.bodySmall)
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
                Text(stringResource(if (lan) R.string.mode_lan else R.string.mode_phone), style = MaterialTheme.typography.labelLarge)
            }
            ProxyModeToggle(mode, onModeChange)
        }
    }
}
