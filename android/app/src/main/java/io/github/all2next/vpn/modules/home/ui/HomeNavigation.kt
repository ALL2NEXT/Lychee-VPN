package io.github.all2next.vpn.modules.home.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.all2next.vpn.shared.model.HomeNavigationStyle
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

@Composable
fun HomeNavigationLayout(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit,
    navigationStyle: HomeNavigationStyle = HomeNavigationStyle.CLASSIC,
    content: @Composable () -> Unit
) {
    when (navigationStyle) {
        HomeNavigationStyle.CLASSIC, HomeNavigationStyle.NATIVE -> {
            // 经典和原生导航沿用原有上下排布与组件。
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    content()
                }
                when (navigationStyle) {
                    HomeNavigationStyle.CLASSIC -> HomeNavigationBar(
                        selectedDestination = selectedDestination,
                        onDestinationSelected = onDestinationSelected
                    )
                    HomeNavigationStyle.NATIVE -> NativeHomeNavigationBar(
                        selectedDestination = selectedDestination,
                        onDestinationSelected = onDestinationSelected
                    )
                    HomeNavigationStyle.CAPSULE -> Unit
                }
            }
        }
        HomeNavigationStyle.CAPSULE -> {
            val hazeState = rememberHazeState()
            val density = LocalDensity.current
            val navigationBarBottomPadding = with(density) {
                WindowInsets.navigationBars.getBottom(this).toDp()
            }
            val contentBottomPadding = 84.dp + navigationBarBottomPadding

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
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                )
            }
        }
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
            val itemWidth = (maxWidth - 8.dp - itemGap * 3) / 4
            val selectedIndex = when (selectedDestination) {
                HomeDestination.HOME -> 0
                HomeDestination.NODE_GROUPING -> 1
                HomeDestination.SUBSCRIPTION_GROUPING -> 2
                HomeDestination.MY -> 3
                HomeDestination.NAVIGATION -> 0
            }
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
                    .height(64.dp)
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
                    CapsuleNavigationItem(
                        selected = selectedDestination == HomeDestination.HOME,
                        selectedIcon = Icons.Rounded.Home,
                        unselectedIcon = Icons.Outlined.Home,
                        label = "首页",
                        onClick = { onDestinationSelected(HomeDestination.HOME) },
                        modifier = Modifier.weight(1f)
                    )
                    CapsuleNavigationItem(
                        selected = selectedDestination == HomeDestination.NODE_GROUPING,
                        selectedIcon = Icons.Rounded.Public,
                        unselectedIcon = Icons.Outlined.Public,
                        label = "地区组",
                        onClick = { onDestinationSelected(HomeDestination.NODE_GROUPING) },
                        modifier = Modifier.weight(1f)
                    )
                    CapsuleNavigationItem(
                        selected = selectedDestination == HomeDestination.SUBSCRIPTION_GROUPING,
                        selectedIcon = Icons.Rounded.Subscriptions,
                        unselectedIcon = Icons.Outlined.Subscriptions,
                        label = "仓库源",
                        onClick = { onDestinationSelected(HomeDestination.SUBSCRIPTION_GROUPING) },
                        modifier = Modifier.weight(1f)
                    )
                    CapsuleNavigationItem(
                        selected = selectedDestination == HomeDestination.MY,
                        selectedIcon = Icons.Rounded.Contacts,
                        unselectedIcon = Icons.Outlined.Contacts,
                        label = "我的",
                        onClick = { onDestinationSelected(HomeDestination.MY) },
                        useGmailContactsIcon = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun NativeHomeNavigationBar(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit
) {
    NavigationBar {
        NativeNavigationItem(
            selected = selectedDestination == HomeDestination.HOME,
            selectedIcon = Icons.Rounded.Home,
            unselectedIcon = Icons.Outlined.Home,
            label = "首页",
            onClick = { onDestinationSelected(HomeDestination.HOME) }
        )
        NativeNavigationItem(
            selected = selectedDestination == HomeDestination.NODE_GROUPING,
            selectedIcon = Icons.Rounded.Public,
            unselectedIcon = Icons.Outlined.Public,
            label = "地区组",
            onClick = { onDestinationSelected(HomeDestination.NODE_GROUPING) }
        )
        NativeNavigationItem(
            selected = selectedDestination == HomeDestination.SUBSCRIPTION_GROUPING,
            selectedIcon = Icons.Rounded.Subscriptions,
            unselectedIcon = Icons.Outlined.Subscriptions,
            label = "仓库源",
            onClick = { onDestinationSelected(HomeDestination.SUBSCRIPTION_GROUPING) }
        )
        NativeNavigationItem(
            selected = selectedDestination == HomeDestination.MY,
            selectedIcon = Icons.Rounded.Contacts,
            unselectedIcon = Icons.Outlined.Contacts,
            label = "我的",
            onClick = { onDestinationSelected(HomeDestination.MY) },
            useGmailContactsIcon = true
        )
    }
}

@Composable
private fun RowScope.CapsuleNavigationItem(
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    onClick: () -> Unit,
    useGmailContactsIcon: Boolean = false,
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

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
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
            if (useGmailContactsIcon) {
                Icon(
                    painter = painterResource(R.drawable.gmail_drawer_contacts),
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
            } else {
                Icon(
                    imageVector = if (selected) selectedIcon else unselectedIcon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = label,
                color = contentColor,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun RowScope.NativeNavigationItem(
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    onClick: () -> Unit,
    useGmailContactsIcon: Boolean = false
) {
    // 使用 Material 3 标准项按内容测量高度，避免 fillMaxHeight 将底栏撑满屏幕。
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            if (useGmailContactsIcon) {
                Icon(
                    painter = painterResource(R.drawable.gmail_drawer_contacts),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Icon(
                    imageVector = if (selected) selectedIcon else unselectedIcon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        label = { Text(text = label, maxLines = 1) },
        alwaysShowLabel = true,
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = MonetThemeOverlay.onSelectedControl,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MonetThemeOverlay.selectedControl,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}

@Composable
fun HomeNavigationBar(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    // 导航背景与主页一致，顶部用细线区分；底部系统手势区域单独保留。
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MonetThemeOverlay.screenBackground,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MonetThemeOverlay.outline.copy(alpha = 0.45f))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                HomeNavigationItem(
                    selected = selectedDestination == HomeDestination.HOME,
                    selectedIcon = Icons.Rounded.Home,
                    unselectedIcon = Icons.Outlined.Home,
                    label = "首页",
                    onClick = { onDestinationSelected(HomeDestination.HOME) }
                )
                HomeNavigationItem(
                    selected = selectedDestination == HomeDestination.NODE_GROUPING,
                    selectedIcon = Icons.Rounded.Public,
                    unselectedIcon = Icons.Outlined.Public,
                    label = "地区组",
                    onClick = { onDestinationSelected(HomeDestination.NODE_GROUPING) }
                )
                HomeNavigationItem(
                    selected = selectedDestination == HomeDestination.SUBSCRIPTION_GROUPING,
                    selectedIcon = Icons.Rounded.Subscriptions,
                    unselectedIcon = Icons.Outlined.Subscriptions,
                    label = "仓库源",
                    onClick = { onDestinationSelected(HomeDestination.SUBSCRIPTION_GROUPING) }
                )
                HomeNavigationItem(
                    selected = selectedDestination == HomeDestination.MY,
                    selectedIcon = Icons.Rounded.Contacts,
                    unselectedIcon = Icons.Outlined.Contacts,
                    label = "我的",
                    onClick = { onDestinationSelected(HomeDestination.MY) },
                    useGmailContactsIcon = true
                )
            }
            Spacer(
                modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
            )
        }
    }
}

@Composable
private fun RowScope.HomeNavigationItem(
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    onClick: () -> Unit,
    useGmailContactsIcon: Boolean = false
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (useGmailContactsIcon) {
                Icon(
                    painter = painterResource(R.drawable.gmail_drawer_contacts),
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Icon(
                    imageVector = if (selected) selectedIcon else unselectedIcon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
            }
            Text(
                text = label,
                color = contentColor,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                maxLines = 1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}
