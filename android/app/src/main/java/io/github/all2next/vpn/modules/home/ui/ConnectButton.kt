package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.ripple
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.isSystemInDarkTheme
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectButton(
    vpnState: VpnState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    customLabel: String? = null,
    showStatusLabel: Boolean = true,
    clickActionLabel: String = "连接当前节点",
    longClickActionLabel: String = "测速方案",
    enabled: Boolean = true,
    isTesting: Boolean = false,
    maxButtonSize: Dp = 200.dp
) {
    val isTransitioning = vpnState != VpnState.CONNECTED && vpnState != VpnState.DISCONNECTED
    val isSpeedTesting = isTesting && !isTransitioning
    val stateLabel = when {
        isSpeedTesting -> "测速中"
        else -> when (vpnState) {
            VpnState.DISCONNECTED -> "未连接"
            VpnState.PREPARING -> "准备连接"
            VpnState.CONNECTING -> "连接中"
            VpnState.CONNECTED -> "已连接"
            VpnState.DISCONNECTING -> "断开中"
        }
    }
    val dark = isSystemInDarkTheme()
    val statusColor = when {
        isSpeedTesting -> if (dark) Color(0xFFD7A6F4) else Color(0xFF7B1FA2)
        vpnState == VpnState.PREPARING || vpnState == VpnState.CONNECTING ->
            if (dark) Color(0xFF90CAF9) else Color(0xFF1565C0)
        vpnState == VpnState.CONNECTED -> if (dark) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
        vpnState == VpnState.DISCONNECTING -> if (dark) Color(0xFFFFCC80) else Color(0xFFEF6C00)
        else -> MaterialTheme.colorScheme.primary
    }
    val configuration = LocalConfiguration.current
    val buttonSize = minOf(maxButtonSize.value, configuration.screenWidthDp * 0.48f)
        .coerceAtLeast(144f).dp
    val gestureEnabled = enabled && !isTransitioning
    val interactionSource = remember { MutableInteractionSource() }
    val longPressEnabled = onLongClick != null && gestureEnabled
    val effectiveLongClick = onLongClick.takeIf { longPressEnabled }
    var labelFontSize by remember(stateLabel, buttonSize) {
        mutableFloatStateOf((buttonSize.value * 0.17f).coerceIn(24f, 34f))
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .background(statusColor.copy(alpha = if (dark) 0.18f else 0.1f))
                .border(2.dp, statusColor, CircleShape)
                .combinedClickable(
                    enabled = gestureEnabled,
                    indication = ripple(bounded = true),
                    interactionSource = interactionSource,
                    onClickLabel = when {
                        !gestureEnabled || isTesting -> null
                        vpnState == VpnState.CONNECTED -> "断开连接"
                        else -> clickActionLabel
                    },
                    onLongClickLabel = if (effectiveLongClick != null) longClickActionLabel else null,
                    onLongClick = effectiveLongClick,
                    onClick = onClick
                )
                .semantics {
                    contentDescription = if (isTesting || vpnState != VpnState.DISCONNECTED) stateLabel else "点击连接"
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = customLabel ?: stateLabel,
                modifier = Modifier.align(Alignment.Center),
                color = statusColor,
                fontSize = labelFontSize.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                onTextLayout = { layout ->
                    if ((layout.didOverflowWidth || layout.didOverflowHeight) && labelFontSize > 20f) {
                        labelFontSize = (labelFontSize - 2f).coerceAtLeast(20f)
                    }
                }
            )
        }

        if (showStatusLabel) {
            Text(
                text = customLabel ?: stateLabel,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = MaterialTheme.typography.labelMedium.fontSize,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }
    }
}
