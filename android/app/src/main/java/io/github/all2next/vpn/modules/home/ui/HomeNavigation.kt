package io.github.all2next.vpn.modules.home.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay

enum class HomeDestination {
    HOME,
    // 保留原枚举值，兼容 Activity 保存的旧导航状态；该入口现在固定显示地区分组。
    NODE_GROUPING,
    SUBSCRIPTION_GROUPING,
    NAVIGATION, // Legacy value for saved Activity state migration.
    MY
}

// 胶囊导航覆盖内容时，供可滚动页面在末尾预留安全空间。
val LocalHomeNavigationContentBottomPadding = compositionLocalOf { 0.dp }

private val capsuleNavigationBarHeight = 64.dp
private val capsuleNavigationVerticalSpacing = 10.dp

private data class HomeNavigationEntry(
    val destination: HomeDestination,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val useContactsPainter: Boolean = false
)

private val homeNavigationEntries = listOf(
    HomeNavigationEntry(
        destination = HomeDestination.HOME,
        label = "首页",
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home
    ),
    HomeNavigationEntry(
        destination = HomeDestination.NODE_GROUPING,
        label = "地区组",
        selectedIcon = Icons.Rounded.Public,
        unselectedIcon = Icons.Outlined.Public
    ),
    HomeNavigationEntry(
        destination = HomeDestination.SUBSCRIPTION_GROUPING,
        label = "仓库源",
        selectedIcon = Icons.Rounded.Subscriptions,
        unselectedIcon = Icons.Outlined.Subscriptions
    ),
    HomeNavigationEntry(
        destination = HomeDestination.MY,
        label = "我的",
        selectedIcon = Icons.Rounded.Contacts,
        unselectedIcon = Icons.Outlined.Contacts,
        useContactsPainter = true
    )
)

@Composable
fun HomeNavigationLayout(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit,
    content: @Composable () -> Unit
) {
    val hazeState = rememberHazeState()
    val density = LocalDensity.current
    val navigationBarBottomInset = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val contentBottomPadding =
        capsuleNavigationBarHeight + capsuleNavigationVerticalSpacing + navigationBarBottomInset

    Box(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalHomeNavigationContentBottomPadding provides contentBottomPadding
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState)
            ) {
                content()
            }
        }
        CapsuleHomeNavigationBar(
            selectedDestination = selectedDestination,
            onDestinationSelected = onDestinationSelected,
            hazeState = hazeState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    horizontal = 24.dp,
                    vertical = capsuleNavigationVerticalSpacing
                )
        )
    }
}

@Composable
private fun CapsuleHomeNavigationBar(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier
) {
    val capsuleShape = RoundedCornerShape(34.dp)
    val controlSurface = MonetThemeOverlay.controlSurface
    val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val rimBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (isDarkSurface) 0.48f else 0.82f),
            MonetThemeOverlay.outline.copy(alpha = 0.24f),
            Color.White.copy(alpha = if (isDarkSurface) 0.12f else 0.28f)
        )
    )
    val hazeStyle = remember(controlSurface) {
        HazeStyle(
            backgroundColor = controlSurface,
            tints = listOf(HazeTint(controlSurface.copy(alpha = 0.42f))),
            blurRadius = 20.dp,
            noiseFactor = 0.08f,
            fallbackTint = HazeTint(controlSurface.copy(alpha = 0.90f))
        )
    }
    val selectedEntry = homeNavigationEntries.firstOrNull {
        it.destination == selectedDestination
    } ?: homeNavigationEntries.first()

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val itemGap = 4.dp
            val itemWidth = (maxWidth - 8.dp - itemGap * 3) / homeNavigationEntries.size
            val selectedIndex = homeNavigationEntries.indexOf(selectedEntry)
            val lensOffset by animateDpAsState(
                targetValue = (itemWidth + itemGap) * selectedIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "capsule-navigation-lens-offset"
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(capsuleNavigationBarHeight)
                    .shadow(elevation = 14.dp, shape = capsuleShape, clip = false)
                    .clip(capsuleShape)
                    .hazeEffect(state = hazeState, style = hazeStyle) {
                        // Android 11 及以下使用主题色磨砂底，避免启动旧系统模糊。
                        blurEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    }
                    .border(width = 1.dp, brush = rimBrush, shape = capsuleShape)
                    .padding(4.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = lensOffset)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(28.dp))
                        .background(MonetThemeOverlay.selectedControl.copy(alpha = 0.58f))
                )
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(itemGap)
                ) {
                    homeNavigationEntries.forEach { entry ->
                        CapsuleNavigationItem(
                            entry = entry,
                            selected = entry == selectedEntry,
                            onClick = { onDestinationSelected(entry.destination) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.CapsuleNavigationItem(
    entry: HomeNavigationEntry,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) MonetThemeOverlay.onSelectedControl
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 200),
        label = "capsule-navigation-content"
    )
    val itemScale by animateFloatAsState(
        targetValue = if (selected) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "capsule-navigation-item-scale"
    )
    val shape = RoundedCornerShape(28.dp)
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = androidx.compose.ui.semantics.Role.Tab,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = itemScale
                    scaleY = itemScale
                }
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (entry.useContactsPainter) {
                Icon(
                    painter = painterResource(R.drawable.gmail_drawer_contacts),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
            } else {
                Icon(
                    imageVector = if (selected) entry.selectedIcon else entry.unselectedIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = entry.label,
                color = contentColor,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}
