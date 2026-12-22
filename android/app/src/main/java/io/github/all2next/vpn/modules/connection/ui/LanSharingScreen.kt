package io.github.all2next.vpn.modules.connection.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.all2next.vpn.modules.connection.data.LanPairing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.all2next.vpn.core.platform.network.NetworkUtils
import io.github.all2next.vpn.modules.connection.api.ConnectionActions
import io.github.all2next.vpn.shared.model.LanInboundSettings
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LanSharingScreen(
    connection: ConnectionActions,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val settings by connection.lanInboundSettings.collectAsStateWithLifecycle()
    val vpnState by connection.vpnState.collectAsStateWithLifecycle()
    val addresses by produceState(initialValue = emptyList<String>(), key1 = context) {
        while (true) {
            value = NetworkUtils.lanIpv4Addresses(context)
            // 热点可能在进入页面后才开启，定时刷新以便及时生成导入 URI。
            delay(2_000)
        }
    }

    var portInput by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var usernameInput by remember(settings.username) { mutableStateOf(settings.username) }
    var passwordInput by remember(settings.password) { mutableStateOf(settings.password) }
    var validationMessage by remember { mutableStateOf<String?>(null) }
    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }

    AppScreenScaffold(
        title = "局域网共享",
        onBack = onBack,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            val status = when {
                !settings.enabled -> "已关闭"
                vpnState == VpnState.CONNECTED -> "正在监听"
                else -> "等待 VPN 启动"
            }
            SettingsListSwitchRow(
                icon = Icons.Outlined.Lan,
                title = "启用共享",
                subtitle = status,
                checked = settings.enabled,
                onCheckedChange = connection::setLanInboundEnabled
            )
            SettingsListRow(
                icon = Icons.Outlined.Settings,
                title = "SOCKS5 接入参数",
                subtitle = "端口 ${settings.port} · 认证${if (settings.username.isNotBlank() && settings.password.isNotBlank()) "已设置" else "未设置"}",
                onClick = { showSettingsDialog = true }
            )
            SettingsListSectionHeader("分享方式")
            LanShareUriPanel(
                settings = settings,
                addresses = addresses,
                pairingAvailable = settings.enabled && addresses.isNotEmpty(),
                onCopy = { uri ->
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("局域网共享", uri))
                    Toast.makeText(context, "URI 已复制", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    if (showSettingsDialog) {
        LanSharingSettingsDialog(
            portInput = portInput,
            usernameInput = usernameInput,
            passwordInput = passwordInput,
            validationMessage = validationMessage,
            onPortChange = { portInput = it.filter(Char::isDigit) },
            onUsernameChange = { usernameInput = it },
            onPasswordChange = { passwordInput = it },
            onDismiss = { showSettingsDialog = false },
            onSave = {
                val validPort = portInput.toIntOrNull()?.takeIf { it in 1..65_535 }
                validationMessage = when {
                    validPort == null -> "请输入 1-65535 之间的端口"
                    usernameInput.isBlank() -> "请输入用户名"
                    passwordInput.isBlank() -> "请输入密码"
                    else -> null
                }
                if (validationMessage == null && validPort != null) {
                    connection.setLanInboundDetails(validPort, usernameInput, passwordInput)
                    showSettingsDialog = false
                }
            }
        )
    }
}

@Composable
private fun LanSharingSettingsDialog(
    portInput: String,
    usernameInput: String,
    passwordInput: String,
    validationMessage: String?,
    onPortChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    AppAlertDialog(
        contentScrolls = true,
        onDismissRequest = onDismiss,
        title = { Text("SOCKS5 接入参数") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = onPortChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("端口") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = usernameInput,
                    onValueChange = onUsernameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("用户名") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = onPasswordChange,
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
            DialogAction(onClick = onSave) { Text("保存并应用") }
        },
        dismissButton = {
            DialogAction(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun LanShareUriPanel(
    settings: LanInboundSettings,
    addresses: List<String>,
    pairingAvailable: Boolean,
    onCopy: (String) -> Unit
) {
    var qrAddress by remember(settings, addresses) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when {
            !settings.enabled -> Text(
                text = "开启局域网共享后生成可导入 URI。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            addresses.isEmpty() -> Text(
                text = "未检测到 Wi-Fi 或以太网 IPv4 地址，请连接局域网后重试。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> {
                if (settings.password.isBlank()) {
                    Text(
                        text = "请先保存局域网共享密码。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                addresses.forEachIndexed { index, address ->
                    val uri = buildSocksImportUri(address, settings)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$address:${settings.port}",
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (index == 0 && pairingAvailable) {
                            androidx.compose.runtime.key(settings, addresses) {
                                PairDesktop(settings, addresses)
                            }
                        }
                        if (settings.password.isNotBlank()) {
                            androidx.compose.material3.IconButton(onClick = { onCopy(uri) }) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Outlined.ContentPaste,
                                    contentDescription = "复制 URI"
                                )
                            }
                            androidx.compose.material3.IconButton(onClick = { qrAddress = address }) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Outlined.QrCode2,
                                    contentDescription = "显示分享二维码"
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
        contentScrolls = true,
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
            DialogAction(onClick = onDismiss) { Text("关闭") }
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
    val username = Uri.encode(settings.username)
    val password = Uri.encode(settings.password)
    return "socks://$username:$password@$address:${settings.port}#LAN-SOCKS5"
}

@Composable
private fun PairDesktop(settings: LanInboundSettings, addresses: List<String>) {
    var open by remember { mutableStateOf(false) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(lifecycle) {
        if (lifecycle != Lifecycle.State.RESUMED) open = false
    }
    TextButton(
        onClick = { open = true },
        contentPadding = PaddingValues(horizontal = 8.dp)
    ) {
        Text("配对")
    }
    if (!open || lifecycle != Lifecycle.State.RESUMED) return
    val approval = remember { CompletableDeferred<Boolean>() }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("请在电脑的 All2Socks 中点击「配对」。90 秒内有效。") }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val sent = withTimeoutOrNull(90_000L) {
                withContext(Dispatchers.IO) {
                    val auth = settings.username.isNotBlank() && settings.password.isNotBlank()
                    LanPairing.share(
                        addresses, settings.port,
                        if (auth) settings.username else "",
                        if (auth) settings.password else "",
                        active = { isActive && open }
                    ) { peer, number ->
                        withContext(Dispatchers.Main) {
                            message = "电脑 $peer 请求配对。请核对两端数字，一致后再发送代理配置。"
                            code = number.chunked(4).joinToString(" ")
                        }
                        approval.await()
                    }
                }
                true
            }
            message = if (sent == true) "配置已发送，请在电脑上确认并保存。" else "配对已超时，请重新发起。"
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            message = "配对已超时，请确认两台设备位于同一局域网。"
        } catch (_: Exception) {
            message = "配对失败，请检查局域网连接并重试。"
        }
        done = true
    }
    AppAlertDialog(
        title = { Text("配对 All2Socks") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message)
                if (code.isNotEmpty()) Text(code, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        onDismissRequest = { open = false },
        confirmButton = {
            if (done) DialogAction(onClick = { open = false }) { Text("完成") }
            else if (code.isNotEmpty()) DialogAction(onClick = { approval.complete(true) }) { Text("一致，发送配置") }
        },
        dismissButton = {
            if (!done) DialogAction(onClick = { open = false }) { Text("取消") }
        }
    )
}
