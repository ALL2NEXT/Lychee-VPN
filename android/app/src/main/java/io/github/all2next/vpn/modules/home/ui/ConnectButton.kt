package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.ui.HomeConnectStateIcon
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.ripple
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.model.HomeIconMotionEffect
import io.github.all2next.vpn.shared.model.VpnState

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConnectButton(
    vpnState: VpnState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    customLabel: String? = null,
    /** 是否显示按钮下方的状态文字。 */
    showStatusLabel: Boolean = true,
    /** 无障碍服务读取的单击和长按动作名称。 */
    clickActionLabel: String = "连接当前节点",
    longClickActionLabel: String = "测速方案",
    enabled: Boolean = true,
    isTesting: Boolean = false,
    /** 四种连接状态的图片均可按当前皮肤方案单独覆盖，未设置时使用内置图片。 */
    customDisconnectedImagePath: String? = null,
    customConnectingImagePath: String? = null,
    customDisconnectingImagePath: String? = null,
    customConnectedImagePath: String? = null,
    disconnectedIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    connectingIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    disconnectingIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    connectedIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    maxButtonSize: Dp = 250.dp
) {
    // 测速方案执行期间底层状态仍可能是 DISCONNECTED，主页视觉上应展示“连接中”。
    val displayState = if (isTesting && vpnState == VpnState.DISCONNECTED) {
        VpnState.CONNECTING
    } else {
        vpnState
    }
    val isConnecting = displayState == VpnState.CONNECTING || displayState == VpnState.DISCONNECTING
    val gestureEnabled = enabled && !isConnecting

    // 自适应按钮大小：取屏幕宽度的 65%，但不超过 250dp
    val configuration = LocalConfiguration.current
    val buttonSize = minOf(maxButtonSize.value.toInt(), (configuration.screenWidthDp * 0.65).toInt())

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val longPressEnabled = onLongClick != null && gestureEnabled && !isConnecting
    val longPressProgress by animateFloatAsState(
        targetValue = if (isPressed && longPressEnabled) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isPressed) {
                LocalViewConfiguration.current.longPressTimeoutMillis.toInt()
            } else {
                120
            },
            easing = if (isPressed) LinearEasing else FastOutSlowInEasing
        ),
        label = "speedTestSchemeLongPressProgress"
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        // 各连接状态继续交叉淡入，图片本身支持 GIF 动图。
        Crossfade(
            targetState = displayState,
            animationSpec = tween(220),
            label = "buttonImage"
        ) { currentState ->
            val iconMotionEffect = when (currentState) {
                VpnState.DISCONNECTED -> disconnectedIconEffect
                VpnState.CONNECTING -> connectingIconEffect
                VpnState.DISCONNECTING -> disconnectingIconEffect
                VpnState.CONNECTED -> connectedIconEffect
            }
            val iconRotation = if (iconMotionEffect == HomeIconMotionEffect.ROTATE) {
                val rotationTransition = rememberInfiniteTransition(
                    label = "homeIconRotation-${currentState.name}"
                )
                val animatedRotation by rotationTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 900, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "homeIconRotation-${currentState.name}"
                )
                animatedRotation
            } else {
                0f
            }
            // 呼吸效果通过透明度往返变化，不影响图标颜色。
            val iconAlpha = if (iconMotionEffect == HomeIconMotionEffect.BREATHE) {
                val breatheTransition = rememberInfiniteTransition(
                    label = "homeIconBreathe-${currentState.name}"
                )
                val animatedAlpha by breatheTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.35f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "homeIconBreathe-${currentState.name}"
                )
                animatedAlpha
            } else {
                1f
            }
            val currentImagePath = when (currentState) {
                VpnState.DISCONNECTED -> customDisconnectedImagePath
                VpnState.CONNECTING -> customConnectingImagePath
                VpnState.DISCONNECTING -> customDisconnectingImagePath
                VpnState.CONNECTED -> customConnectedImagePath
            }
            Box(
                modifier = Modifier.size(buttonSize.dp),
                contentAlignment = Alignment.Center
            ) {
                HomeConnectStateIcon(
                    imagePath = currentImagePath,
                    state = currentState,
                    contentDescription = when (currentState) {
                        VpnState.DISCONNECTED -> "点击连接 VPN"
                        VpnState.CONNECTING -> "VPN 连接中"
                        VpnState.DISCONNECTING -> "VPN 断开中"
                        VpnState.CONNECTED -> "VPN 已连接"
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            rotationZ = iconRotation
                            alpha = iconAlpha
                        }
                )
                // 手势层裁剪为圆形，图片本身保持完整显示，避免透明图片的角落可触发。
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .combinedClickable(
                            enabled = gestureEnabled,
                            indication = ripple(bounded = true),
                            interactionSource = interactionSource,
                            onClickLabel = if (!isTesting && vpnState == VpnState.DISCONNECTED) clickActionLabel else null,
                            onLongClickLabel = if (onLongClick != null) longClickActionLabel else null,
                            onLongClick = onLongClick,
                            onClick = onClick
                        )
                        .semantics {
                            this.contentDescription = when (displayState) {
                                VpnState.CONNECTED -> "已连接"
                                VpnState.CONNECTING -> "连接中"
                                VpnState.DISCONNECTING -> "断开中"
                                VpnState.DISCONNECTED -> "点击连接"
                            }
                        }
                )
                if (longPressEnabled && longPressProgress > 0f) {
                    CircularProgressIndicator(
                        progress = longPressProgress,
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 5.dp
                    )
                }
            }
        }

        if (showStatusLabel) {
            Spacer(modifier = Modifier.height(16.dp))

            // 状态文本
            Text(
                text = customLabel ?: when (vpnState) {
                    VpnState.CONNECTED -> "已连接"
                    VpnState.CONNECTING -> "连接中..."
                    VpnState.DISCONNECTING -> "断开中..."
                    VpnState.DISCONNECTED -> "点击连接"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (customLabel != null) 18.sp else 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = if (customLabel != null) 26.sp else 20.sp
            )
        }
    }
}
