package io.github.all2next.vpn.modules.home.ui

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay

@Composable
internal fun Modifier.liquidGlassCapsule(
    hazeState: HazeState,
    shape: Shape,
    enableRefraction: Boolean
): Modifier {
    val context = LocalContext.current
    val density = LocalDensity.current
    val controlSurface = MonetThemeOverlay.controlSurface
    val hazeStyle = remember(controlSurface) {
        HazeStyle(
            backgroundColor = controlSurface,
            tints = listOf(HazeTint(controlSurface.copy(alpha = 0.30f))),
            blurRadius = 20.dp,
            noiseFactor = 0.08f,
            fallbackTint = HazeTint(controlSurface.copy(alpha = 0.90f))
        )
    }
    val shader = remember(context, enableRefraction) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !enableRefraction) {
            null
        } else {
            runCatching {
                context.resources.openRawResource(R.raw.liquid_glass_shader)
                    .bufferedReader()
                    .use { RuntimeShader(it.readText()) }
            }.getOrNull()
        }
    }
    val renderEffect = remember(shader) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shader?.let { runtimeShader ->
                runCatching {
                    AndroidRenderEffect.createRuntimeShaderEffect(runtimeShader, "img")
                        .asComposeRenderEffect()
                }.getOrNull()
            }
        } else {
            null
        }
    }

    return when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> {
            then(Modifier.clip(shape).background(controlSurface.copy(alpha = 0.90f), shape))
        }

        else -> {
            var glassModifier: Modifier = Modifier
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && enableRefraction) {
                glassModifier = glassModifier.graphicsLayer {
                    if (shader != null && renderEffect != null && size.width > 0f && size.height > 0f) {
                        this.renderEffect = runCatching {
                            shader.setFloatUniform("resolution", size.width, size.height)
                            shader.setFloatUniform("cornerRadius", with(density) { 28.dp.toPx() })
                            shader.setFloatUniform("thickness", with(density) { 14.dp.toPx() })
                            shader.setFloatUniform("refractIndex", 1.18f)
                            shader.setFloatUniform(
                                "tintColor",
                                controlSurface.red,
                                controlSurface.green,
                                controlSurface.blue,
                                controlSurface.alpha
                            )
                            renderEffect
                        }.getOrNull()
                    } else {
                        this.renderEffect = null
                    }
                }
            }
            then(
                glassModifier
                    .clip(shape)
                    .hazeEffect(state = hazeState, style = hazeStyle)
            )
        }
    }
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
