package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Subscriptions
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow

enum class HomeDestination {
    HOME,
    NODE_GROUPING,
    SUBSCRIPTION_GROUPING,
    NAVIGATION, // 保留旧版保存状态迁移入口。
    MY
}

/** 胶囊导航覆盖内容时，各一级页面用它为可滚动内容预留底部空间。 */
val LocalHomeNavigationContentBottomPadding = compositionLocalOf { 0.dp }

/** 当前一级标签被再次点选时发射目标页面。 */
val LocalHomeTabReselectFlow: androidx.compose.runtime.ProvidableCompositionLocal<Flow<HomeDestination>> =
    compositionLocalOf { emptyFlow() }

private val homeNavigationItems = listOf(
    CapsuleNavItem(
        label = "首页",
        selectedIcon = Icons.Rounded.Home,
        unselectedIcon = Icons.Outlined.Home
    ),
    CapsuleNavItem(
        label = "地区组",
        selectedIcon = Icons.Rounded.Public,
        unselectedIcon = Icons.Outlined.Public
    ),
    CapsuleNavItem(
        label = "仓库源",
        selectedIcon = Icons.Rounded.Subscriptions,
        unselectedIcon = Icons.Outlined.Subscriptions
    ),
    CapsuleNavItem(
        label = "我的",
        selectedIcon = Icons.Rounded.Contacts,
        unselectedIcon = Icons.Outlined.Contacts,
        iconPainterRes = R.drawable.gmail_drawer_contacts
    )
)

private val homeNavigationDestinations = listOf(
    HomeDestination.HOME,
    HomeDestination.NODE_GROUPING,
    HomeDestination.SUBSCRIPTION_GROUPING,
    HomeDestination.MY
)

@Composable
fun HomeNavigationLayout(
    selectedDestination: HomeDestination,
    onDestinationSelected: (HomeDestination) -> Unit,
    liquidGlassEnabled: Boolean,
    navigationModalVisible: Boolean,
    tabReselectFlow: MutableSharedFlow<HomeDestination>,
    content: @Composable () -> Unit
) {
    val hazeState = if (liquidGlassEnabled && !navigationModalVisible) {
        rememberHazeState()
    } else {
        null
    }
    val hazeSourceModifier = hazeState?.let { Modifier.hazeSource(it) } ?: Modifier
    val density = LocalDensity.current
    val navigationBarBottomInset = with(density) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val contentBottomPadding =
        CapsuleNavigationBarHeight + CapsuleNavigationVerticalMargin + navigationBarBottomInset
    val selectedIndex = homeNavigationDestinations.indexOf(selectedDestination)
        .takeIf { it >= 0 }
        ?: homeNavigationDestinations.indexOf(HomeDestination.HOME)

    Box(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalHomeNavigationContentBottomPadding provides contentBottomPadding,
            LocalHomeTabReselectFlow provides tabReselectFlow
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(hazeSourceModifier)
                    .background(MonetThemeOverlay.screenBackground)
            ) {
                content()
            }
        }

        if (!navigationModalVisible) {
            if (hazeState != null) {
                BottomNavigationFadeScrim(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                )
            }

            FloatingCapsuleNavBar(
                items = homeNavigationItems,
                selectedIndex = selectedIndex,
                onSelect = { index ->
                    homeNavigationDestinations.getOrNull(index)?.let(onDestinationSelected)
                },
                onReselect = { index ->
                    homeNavigationDestinations.getOrNull(index)?.let { destination ->
                        tabReselectFlow.tryEmit(destination)
                    }
                },
                hazeState = hazeState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        horizontal = CapsuleNavigationHorizontalMargin,
                        vertical = CapsuleNavigationVerticalMargin
                    )
            )
        }
    }
}
