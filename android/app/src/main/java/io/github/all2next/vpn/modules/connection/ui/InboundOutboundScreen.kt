package io.github.all2next.vpn.modules.connection.ui

import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.modules.node.api.NodeGroups
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import kotlinx.coroutines.flow.StateFlow
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverDetectionCard
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverGroupOption
import io.github.all2next.vpn.modules.connection.failover.ui.FailoverTransferCard
import io.github.all2next.vpn.modules.connection.failover.ui.OutboundHysteriaCard
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.ProxyCore
import io.github.all2next.vpn.shared.model.VpnInboundMode
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListChoiceRow
import io.github.all2next.vpn.core.platform.network.NetworkUtils

/** 入站与出站共用一个设置入口，通过顶部标签切换配置内容。 */
@Composable
internal fun InboundOutboundScreen(
    connection: ConnectionActions,
    nodes: NodeGroups,
    userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>,
    onBack: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    AppScreenScaffold(
        title = "出入站",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("入站") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("出站") }
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (selectedTab == 0) {
                    InboundContent(connection)
                } else {
                    OutboundContent(connection, nodes, userSubscriptionGroups)
                }
            }
        }
    }
}

@Composable
private fun InboundContent(screenState: ConnectionActions) {
    val context = LocalContext.current
    val vpnInboundSettings by screenState.vpnInboundSettings.collectAsStateWithLifecycle()
    val lanInbound by screenState.lanInboundSettings.collectAsStateWithLifecycle()
    val vpnState by screenState.vpnState.collectAsStateWithLifecycle()
    val lanIpv4Addresses by produceState(initialValue = emptyList<String>(), key1 = context) {
        while (true) {
            value = NetworkUtils.lanIpv4Addresses(context)
            // 热点可能在进入面板后才开启，定时刷新以便及时生成导入 URI。
            delay(2_000)
        }
    }

    var portInput by remember(lanInbound.port) { mutableStateOf(lanInbound.port.toString()) }
    var usernameInput by remember(lanInbound.username) { mutableStateOf(lanInbound.username) }
    var passwordInput by remember(lanInbound.password) { mutableStateOf(lanInbound.password) }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var showLanInboundDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CoreSection(title = "VPN 入站") {
            val enabled = vpnState == VpnState.CONNECTED || vpnState == VpnState.DISCONNECTED
            ProxyCore.entries.forEach { core ->
                val selected = vpnInboundSettings.modeFor(core)
                SettingsListChoiceRow(
                    icon = Icons.Outlined.Lan,
                    title = core.displayName,
                    subtitle = selected.displayName,
                    options = VpnInboundMode.entries.filter { it.supports(core) },
                    selected = selected,
                    optionLabel = VpnInboundMode::displayName,
                    enabled = enabled,
                    onSelected = { screenState.setVpnInboundMode(core, it) }
                )
            }
        }

        CoreSection(title = "SOCKS5 入站") {
                InboundCard(
                    title = "本地 SOCKS5 入站",
                    description = "监听回环地址，供应用内探测和 HEV 模式使用。",
                    status = if (vpnState == VpnState.CONNECTED) "运行中" else "VPN 启动后运行"
                )

                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "局域网 SOCKS5 入站",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (lanInbound.enabled) {
                                        if (vpnState == VpnState.CONNECTED) "正在监听" else "等待 VPN 启动"
                                    } else {
                                        "已关闭"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Switch(
                                checked = lanInbound.enabled,
                                onCheckedChange = screenState::setLanInboundEnabled
                            )
                        }

                        Text(
                            text = "VPN 运行后监听 0.0.0.0:${lanInbound.port}，局域网设备通过 SOCKS5 使用核心出站。",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "接入参数",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "端口 ${lanInbound.port} · 认证${if (lanInbound.username.isNotBlank() && lanInbound.password.isNotBlank()) "已设置" else "未设置"}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { showLanInboundDialog = true }) {
                                Text("配置")
                            }
                        }

                        LanShareUriPanel(
                            settings = lanInbound,
                            addresses = lanIpv4Addresses,
                            onCopy = { uri ->
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText("局域网 SOCKS5", uri)
                                )
                                Toast.makeText(context, "URI 已复制", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    Divider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
        }
    }

    if (showLanInboundDialog) {
        AppAlertDialog(
            onDismissRequest = { showLanInboundDialog = false },
            title = { Text("局域网 SOCKS5 入站") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter(Char::isDigit) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("用户名") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("密码") },
                        singleLine = true
                    )
                    validationMessage?.let { message ->
                        Text(
                            text = message,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val validPort = portInput.toIntOrNull()?.takeIf { it in 1..65_535 }
                        val message = when {
                            validPort == null -> "请输入 1-65535 之间的端口"
                            usernameInput.isBlank() -> "请输入用户名"
                            passwordInput.isBlank() -> "请输入密码"
                            else -> null
                        }
                        validationMessage = message
                        if (message == null && validPort != null) {
                            screenState.setLanInboundDetails(
                                port = validPort,
                                username = usernameInput,
                                password = passwordInput
                            )
                            showLanInboundDialog = false
                        }
                    }
                ) {
                    Text("保存并应用")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLanInboundDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}
/** 只展示核心实际的出站对象；节点选择仍由主页节点列表负责。 */
@Composable
private fun OutboundContent(
    screenState: ConnectionActions,
    nodes: NodeGroups,
    userSubscriptionGroups: StateFlow<List<NodeGroupSummary>>
) {
    val currentNode by nodes.currentNode.collectAsStateWithLifecycle()
    val failoverSettings by screenState.failoverSettings.collectAsStateWithLifecycle()
    val failoverStatus by screenState.failoverRuntimeStatus.collectAsStateWithLifecycle()
    val availableNodes by nodes.allWarehouseNodes.collectAsStateWithLifecycle()
    val subscriptionGroups by nodes.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by userSubscriptionGroups.collectAsStateWithLifecycle()
    val countryOptions by nodes.countryOptions.collectAsStateWithLifecycle()
    val hysteriaBandwidthEnabled by screenState.hysteriaBandwidthEnabled.collectAsStateWithLifecycle()
    val hysteriaUpMbps by screenState.hysteriaUpMbps.collectAsStateWithLifecycle()
    val hysteriaDownMbps by screenState.hysteriaDownMbps.collectAsStateWithLifecycle()
    val isHysteriaBandwidthAdapting by screenState.isHysteriaBandwidthAdapting.collectAsStateWithLifecycle()
    val failoverGroups = remember(availableNodes, subscriptionGroups, personalGroups, countryOptions) {
        buildList {
            subscriptionGroups.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = NodeGroupKey.Subscription(group.sourceId).value,
                        name = "官方源 · ${group.name}",
                        nodeCount = availableNodes.count { it.subscriptionSourceId == group.sourceId }
                    )
                )
            }
            personalGroups.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = group.id,
                        name = "私人源 · ${group.name}",
                        nodeCount = group.nodeCount
                    )
                )
            }
            countryOptions.forEach { group ->
                add(
                    FailoverGroupOption(
                        id = NodeGroupKey.Country(group.code).value,
                        name = "地区组 · ${group.name}",
                        nodeCount = group.nodeCount
                    )
                )
            }
        }.filter { it.nodeCount > 0 }.distinctBy(FailoverGroupOption::id)
    }

    var hysteriaUpMbpsInput by remember(hysteriaUpMbps) {
        mutableStateOf(hysteriaUpMbps.toString())
    }
    var hysteriaDownMbpsInput by remember(hysteriaDownMbps) {
        mutableStateOf(hysteriaDownMbps.toString())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CoreSection(title = "核心出站") {
                OutboundHysteriaCard(
                    enabled = hysteriaBandwidthEnabled,
                    upMbpsInput = hysteriaUpMbpsInput,
                    downMbpsInput = hysteriaDownMbpsInput,
                    isAdapting = isHysteriaBandwidthAdapting,
                    onEnabledChange = screenState::setHysteriaBandwidthEnabled,
                    onUpMbpsChange = { value ->
                        hysteriaUpMbpsInput = value.filter(Char::isDigit)
                        value.toIntOrNull()?.let { upMbpsValue ->
                            screenState.setHysteriaUpMbps(upMbpsValue.coerceIn(0, 100_000))
                        }
                    },
                    onDownMbpsChange = { value ->
                        hysteriaDownMbpsInput = value.filter(Char::isDigit)
                        value.toIntOrNull()?.let { downMbpsValue ->
                            screenState.setHysteriaDownMbps(downMbpsValue.coerceIn(0, 100_000))
                        }
                    },
                    onAdapt = screenState::adaptHysteriaBandwidth
                )
        }
        CoreSection(
            title = "故障转移",
            trailingContent = {
                Switch(
                    checked = failoverSettings.detection.enabled,
                    onCheckedChange = screenState::setFailoverDetectionEnabled
                )
            }
        ) {
            FailoverDetectionCard(
                settings = failoverSettings.detection,
                runtimeStatus = failoverStatus,
                onSave = screenState::setFailoverDetection
            )
            FailoverTransferCard(
                settings = failoverSettings.transfer,
                currentNodeId = currentNode?.id,
                nodes = availableNodes,
                groups = failoverGroups,
                observeGroupNodes = nodes::observeFailoverTargetGroupNodes,
                onChange = screenState::setFailoverTransferStrategy
            )
        }
    }
}

@Composable
private fun LanShareUriPanel(
    settings: LanInboundSettings,
    addresses: List<String>,
    onCopy: (String) -> Unit
) {
    var qrAddress by remember(settings, addresses) { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "分享配置",
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        when {
            !settings.enabled -> Text(
                text = "开启局域网入站后生成可导入 URI。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            settings.password.isBlank() -> Text(
                text = "请先保存局域网入站密码。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.error
            )
            addresses.isEmpty() -> Text(
                text = "未检测到 Wi-Fi 或以太网 IPv4 地址，请连接局域网后重试。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> addresses.forEach { address ->
                val uri = buildSocksImportUri(address, settings)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SOCKS5 · $address:${settings.port}",
                            modifier = Modifier.weight(1f),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(onClick = { onCopy(uri) }) {
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = "复制 URI"
                            )
                        }
                        IconButton(onClick = { qrAddress = address }) {
                            Icon(
                                imageVector = Icons.Outlined.QrCode2,
                                contentDescription = "显示分享二维码"
                            )
                        }
                    }
                    Divider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    qrAddress?.let { address ->
        LanShareQrDialog(
            address = "$address:${settings.port}",
            uri = buildSocksImportUri(address, settings),
            onDismiss = { qrAddress = null }
        )
    }
}

@Composable
private fun LanShareQrDialog(address: String, uri: String, onDismiss: () -> Unit) {
    val qrCode by produceState<Result<ImageBitmap>?>(initialValue = null, key1 = uri) {
        value = withContext(Dispatchers.Default) {
            runCatching { createShareQrCode(uri) }
        }
    }
    val image = qrCode?.getOrNull()

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("扫码导入") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(text = "SOCKS5 · $address", style = MaterialTheme.typography.bodySmall)
                when {
                    image != null -> Image(
                        bitmap = image,
                        contentDescription = "SOCKS5 配置分享二维码",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .background(Color.White),
                        filterQuality = FilterQuality.None
                    )
                    qrCode == null -> CircularProgressIndicator()
                    else -> Text(
                        text = "二维码生成失败，请使用剪贴板图标复制配置。",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private fun createShareQrCode(uri: String): ImageBitmap {
    val matrix = QRCodeWriter().encode(
        uri,
        BarcodeFormat.QR_CODE,
        512,
        512,
        mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4
        )
    )
    val pixels = IntArray(matrix.width * matrix.height) { index ->
        if (matrix[index % matrix.width, index / matrix.width]) {
            android.graphics.Color.BLACK
        } else {
            android.graphics.Color.WHITE
        }
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        .asImageBitmap()
}

private fun buildSocksImportUri(address: String, settings: LanInboundSettings): String {
    // v2rayN 等客户端的 SOCKS 导入器要求明文 URL 结构，不能使用整段 Base64。
    val username = Uri.encode(settings.username)
    val password = Uri.encode(settings.password)
    return "socks://${username}:${password}@${address}:${settings.port}#LAN-SOCKS5"
}

@Composable
private fun CoreSection(
    title: String,
    trailingContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            trailingContent?.invoke()
        }
        content()
    }
}

@Composable
private fun InboundCard(
    title: String,
    description: String,
    status: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = status,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = description,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Divider(
            modifier = Modifier.padding(horizontal = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}
