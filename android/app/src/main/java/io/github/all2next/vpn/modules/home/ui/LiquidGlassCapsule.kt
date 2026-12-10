package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay

/** 两种导航外观复用同一布局；纯色分支不会创建 Haze 效果节点。 */
@Composable
internal fun Modifier.capsuleNavigationAppearance(
    hazeState: HazeState?,
    shape: RoundedCornerShape
): Modifier {
    val controlSurface = MonetThemeOverlay.controlSurface
    if (hazeState == null) {
        return then(
            Modifier
                .clip(shape)
                .background(controlSurface.copy(alpha = 1f), shape)
        )
    }

    val glassStyle = remember(controlSurface, shape) {
        GlassStyle.regular.then {
            tint(controlSurface.copy(alpha = 0.22f))
            chromaticAberrationStrength(0.14f)
            shape(shape)
        }
    }
    return then(
        Modifier.hazeGlass(
            input = HazeInput.Sources(hazeState),
            style = glassStyle,
            performanceMode = HazePerformanceMode.Default
        )
    )
}

@Composable
internal fun BottomNavigationFadeScrim(modifier: Modifier = Modifier) {
    val background = MonetThemeOverlay.screenBackground
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        background.copy(alpha = 0f),
                        background.copy(alpha = 0.58f)
                    )
                )
            )
    )
}
