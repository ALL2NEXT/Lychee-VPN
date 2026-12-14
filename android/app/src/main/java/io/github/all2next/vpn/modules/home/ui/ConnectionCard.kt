package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.Node

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun rememberConnectionButtonState(source: StateFlow<VpnState>): MutableState<VpnState> {
    val state = remember(source) { mutableStateOf(source.value) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(source, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            source.collect { state.value = source.value }
        }
    }
    return state
}

@Composable
internal fun HomeSelectionCard(
    stacked: Boolean = false,
    name: String,
    groupType: String?,
    node: Node?,
    vpnState: VpnState,
    autoSelecting: Boolean,
    running: Boolean,
    onPreferred: () -> Unit,
    onDirect: () -> Unit,
    onCancelSelection: () -> Unit,
    onCancelConnection: () -> Unit,
    onDisconnect: () -> Unit,
    onGroupSwitchClick: () -> Unit,
    onNodeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val connected = vpnState == VpnState.CONNECTED
    val connecting = vpnState == VpnState.PREPARING || vpnState == VpnState.CONNECTING
    val idle = (connected || vpnState == VpnState.DISCONNECTED) && !autoSelecting && !running
    val status = when {
        connecting -> if (vpnState == VpnState.PREPARING) "准备连接" else "连接中"
        vpnState == VpnState.DISCONNECTING -> "断开中"
        autoSelecting -> if (connected) "已连接 · 优选中" else "正在优选"
        connected -> "已连接"
        else -> "未连接"
    }
    val cards: @Composable (Modifier) -> Unit = { card ->
        SelectionTile(card, Icons.Outlined.Layers, "分组", name, groupType ?: "选择分组后优选", idle, onGroupSwitchClick, true) {
            Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                if (connecting || autoSelecting || vpnState == VpnState.DISCONNECTING) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                } else {
                    Box(Modifier.size(7.dp).background(
                        if (connected) Color(0xFF7BE4B0) else LocalContentColor.current.copy(alpha = 0.6f), CircleShape
                    ))
                }
                Text(status, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
            }
            Button(
                onClick = when {
                    autoSelecting -> onCancelSelection
                    connected -> onDisconnect
                    else -> onPreferred
                },
                enabled = autoSelecting || connected || (idle && groupType != null),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    disabledContainerColor = LocalContentColor.current.copy(alpha = 0.16f),
                    disabledContentColor = LocalContentColor.current.copy(alpha = 0.7f)
                ),
                contentPadding = actionPadding
            ) {
                Text(when {
                    autoSelecting -> "取消优选"
                    connected -> "断开连接"
                    else -> "优选连接"
                })
            }
            if (connected) {
                Text(
                    if (autoSelecting) "断开连接" else "重新优选",
                    Modifier.fillMaxWidth().clickable(
                        enabled = autoSelecting || (idle && groupType != null),
                        role = Role.Button,
                        onClick = if (autoSelecting) onDisconnect else onPreferred
                    ).padding(vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        SelectionTile(
            card, Icons.Outlined.Link, if (connected) "当前线路" else "线路",
            node?.let { "${it.getRegionMarker()} ${it.getDisplayName()}".trim() } ?: "未选择线路",
            node?.type?.name ?: "选择线路后直连", idle, onNodeClick, false
        ) {
            if (connecting) {
                TextButton(onClick = onCancelConnection, modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(0.dp)) { Text("取消连接") }
            }
            Button(
                onClick = onDirect, enabled = idle && node != null, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.surface),
                contentPadding = actionPadding
            ) { Text(if (connected) "重新连接" else "直接连接") }
            if (connected) Spacer(Modifier.height(32.dp))
        }
    }
    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { cards(Modifier.fillMaxWidth()) }
    } else {
        Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

private val actionPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)

@Composable
private fun SelectionTile(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    enabled: Boolean,
    onSelect: () -> Unit,
    emphasized: Boolean,
    actions: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = RoundedCornerShape(22.dp),
        color = if (emphasized) colors.primary else colors.surface,
        contentColor = if (emphasized) colors.onPrimary else colors.onSurface) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Column(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onSelect)
                .padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(18.dp), tint = if (emphasized) colors.onPrimary else colors.primary)
                    Text(label, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp))
                }
                Text(value, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = LocalContentColor.current.copy(alpha = 0.8f), overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            actions()
        }
    }
}
