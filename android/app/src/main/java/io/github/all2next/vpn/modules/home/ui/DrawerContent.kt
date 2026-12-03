package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DrawerContent(
    onOpenNetworkSettings: () -> Unit,
    onOpenDnsSettings: () -> Unit = {},
    onOpenCoreSettings: () -> Unit = {},
    onOpenRoutingAssets: () -> Unit = {},
    onOpenRegionLookupSettings: () -> Unit = {},
    onOpenSplitRoutingSettings: () -> Unit = {},
    onOpenLanSharing: () -> Unit = {},
    onOpenFailoverSettings: () -> Unit = {},
    onOpenNodeTests: () -> Unit = {},
    onOpenAppearanceSettings: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(280.dp)
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .padding(bottom = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                modifier = Modifier.padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 12.dp,
                    bottom = 12.dp
                ),
                color = MaterialTheme.colorScheme.primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            DrawerGroupHeader("网络连接")
            DrawerMenuItem(
                icon = Icons.Outlined.Settings,
                iconResource = R.drawable.gmail_drawer_settings,
                title = "网络设置",
                onClick = onOpenNetworkSettings
            )
            DrawerMenuItem(
                icon = Icons.Outlined.Memory,
                title = "核心设置",
                onClick = onOpenCoreSettings
            )
            DrawerMenuItem(
                icon = Icons.Outlined.Lan,
                title = "局域网共享",
                onClick = onOpenLanSharing
            )
            DrawerMenuItem(
                icon = Icons.Outlined.Refresh,
                title = "故障转移",
                onClick = onOpenFailoverSettings
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            DrawerGroupHeader("流量路由")
            DrawerMenuItem(
                icon = Icons.Outlined.Route,
                title = "分流设置",
                onClick = onOpenSplitRoutingSettings
            )
            DrawerMenuItem(
                icon = Icons.Outlined.Dns,
                title = "DNS 设置",
                onClick = onOpenDnsSettings
            )
            DrawerMenuItem(
                icon = Icons.Outlined.FolderOpen,
                title = "路由资源",
                onClick = onOpenRoutingAssets
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            DrawerGroupHeader("节点管理")
            DrawerMenuItem(
                icon = Icons.Outlined.FlashOn,
                title = "节点测试",
                onClick = onOpenNodeTests
            )
            DrawerMenuItem(
                icon = Icons.Outlined.Search,
                title = "地区查询",
                onClick = onOpenRegionLookupSettings
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            DrawerGroupHeader("个性化")
            DrawerMenuItem(
                icon = Icons.Outlined.Palette,
                title = "外观设置",
                onClick = onOpenAppearanceSettings
            )

            Spacer(modifier = Modifier.height(12.dp))
        }

    }
}

@Composable
private fun DrawerGroupHeader(title: String) {
    SettingsListSectionHeader(
        title = title,
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 24.dp,
            top = 12.dp,
            end = 24.dp,
            bottom = 4.dp
        )
    )
}

@Composable
private fun DrawerMenuItem(
    icon: ImageVector,
    iconResource: Int? = null,
    title: String,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
        },
        // 抽屉菜单项用于页面导航，按压反馈由组件自带的涟漪效果提供。
        selected = false,
        onClick = onClick,
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .height(48.dp),
        icon = {
            if (iconResource != null) {
                Icon(
                    painter = painterResource(iconResource),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
            }
        },
        shape = RoundedCornerShape(24.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = MonetThemeOverlay.selectedControl,
            selectedIconColor = MonetThemeOverlay.onSelectedControl,
            selectedTextColor = MonetThemeOverlay.onSelectedControl,
            unselectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onBackground
        )
    )
}
