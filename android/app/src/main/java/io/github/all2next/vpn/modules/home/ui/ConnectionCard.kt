package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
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
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = colors.surface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (connecting || autoSelecting || vpnState == VpnState.DISCONNECTING) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Box(Modifier.size(10.dp).background(if (connected) Color(0xFF279960) else colors.outline, CircleShape))
                }
                val status = when {
                    connecting -> if (vpnState == VpnState.PREPARING) "准备连接" else "连接中"
                    vpnState == VpnState.DISCONNECTING -> "断开中"
                    autoSelecting -> if (connected) "已连接 · 优选中" else "正在优选线路"
                    connected -> "已连接"
                    else -> "未连接"
                }
                Text(status, Modifier.weight(1f).padding(horizontal = 10.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (connected) {
                    FilledTonalButton(onClick = onDisconnect, colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.errorContainer, contentColor = colors.onErrorContainer
                    ), contentPadding = actionPadding) { Text("断开连接") }
                } else if (connecting) {
                    TextButton(onClick = onCancelConnection, contentPadding = actionPadding) { Text("取消连接") }
                }
            }
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            SelectionRow(groupType?.let { "分组 · $it" } ?: "分组", name, idle, onGroupSwitchClick) {
                Button(
                    onClick = if (autoSelecting) onCancelSelection else onPreferred,
                    enabled = autoSelecting || (idle && groupType != null),
                    contentPadding = actionPadding
                ) {
                    Text(when {
                        autoSelecting -> "取消优选"
                        connected -> "重新优选"
                        else -> "优选连接"
                    })
                }
            }
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            SelectionRow(
                if (connected) "当前线路" else "线路",
                node?.let { "${it.getRegionMarker()} ${it.getDisplayName()}".trim() } ?: "未选择线路",
                idle, onNodeClick
            ) {
                FilledTonalButton(onClick = onDirect, enabled = idle && node != null, contentPadding = actionPadding) {
                    Text(if (connected) "重新连接" else "直接连接")
                }
            }
        }
    }
}

private val actionPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

@Composable
private fun SelectionRow(
    label: String,
    value: String,
    enabled: Boolean,
    onSelect: () -> Unit,
    action: @Composable () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.weight(1f).clickable(enabled = enabled, role = Role.Button, onClick = onSelect)
            .heightIn(min = 62.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action()
    }
}
