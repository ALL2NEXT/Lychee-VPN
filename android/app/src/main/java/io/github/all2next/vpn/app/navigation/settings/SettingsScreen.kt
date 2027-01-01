package io.github.all2next.vpn.app.navigation.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.R
import io.github.all2next.vpn.app.navigation.AppRoute
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.DialogAction
import io.github.all2next.vpn.shared.ui.MainTabTitleStyle
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.flow.Flow

@Composable
internal fun SettingsScreen(
    bottomPadding: Dp,
    reselectEvents: Flow<Unit>,
    onBack: () -> Unit,
    navigateTo: (String) -> Unit
) {
    val scrollState = rememberScrollState()
    var showPerAppInformation by rememberSaveable { mutableStateOf(false) }
    var showRoutingInformation by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { scrollState.animateScrollTo(0) }
    }
    AppScreenScaffold(
        title = "设置",
        titleStyle = MainTabTitleStyle,
        onBack = onBack,
        showBackNavigation = false,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        contentPadding = PaddingValues(horizontal = 16.dp)
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(scrollState).padding(top = 8.dp, bottom = bottomPadding + 16.dp)) {
            SettingsGroup {
                SettingsListRow(Icons.Outlined.AccountCircle, "账户", "账户信息、会员、流量与通知", onClick = { navigateTo(AppRoute.accountSettingsDetail(AccountSettingsPage.OVERVIEW.routeKey)) })
            }
            SettingsListSectionHeader("网络与连接")
            SettingsGroup {
                SettingsListRow(Icons.Outlined.Settings, "网络设置", "", onClick = { navigateTo(AppRoute.NETWORK_SETTINGS) })
                SettingsListRow(Icons.Outlined.Lan, "局域网共享", "", onClick = { navigateTo(AppRoute.LAN_SHARING) })
            }
            SettingsListSectionHeader("分流")
            SettingsGroup {
                SettingsListRow(
                    icon = Icons.Outlined.Route,
                    title = stringResource(R.string.routing_rules),
                    subtitle = "",
                    onClick = { navigateTo(AppRoute.CORE_ROUTING) },
                    trailingContent = {
                        SettingsInfoTrailingAction(
                            contentDescription = stringResource(R.string.routing_rules_information),
                            onClick = { showRoutingInformation = true }
                        )
                    }
                )
                SettingsListRow(
                    icon = Icons.Outlined.Android,
                    title = stringResource(R.string.per_app_inbound_settings),
                    subtitle = "",
                    onClick = { navigateTo(AppRoute.PER_APP_INBOUND) },
                    trailingContent = {
                        SettingsInfoTrailingAction(
                            contentDescription = stringResource(R.string.per_app_inbound_information),
                            onClick = { showPerAppInformation = true }
                        )
                    }
                )
                SettingsListRow(
                    icon = Icons.Outlined.Dns,
                    title = stringResource(R.string.dns_settings),
                    subtitle = "",
                    onClick = { navigateTo(AppRoute.DNS_SETTINGS) }
                )
            }
            SettingsListSectionHeader("测速")
            SettingsGroup {
                SettingsListRow(Icons.Outlined.FlashOn, "节点测试设置", "", onClick = { navigateTo(AppRoute.SPEED_TEST_SETTINGS) })
            }
            SettingsListSectionHeader("内核与资源")
            SettingsGroup {
                SettingsListRow(Icons.Outlined.Memory, "核心设置", "", onClick = { navigateTo(AppRoute.CORE_SETTINGS) })
                SettingsListRow(Icons.Outlined.FolderOpen, "资源文件", "", onClick = { navigateTo(AppRoute.ROUTING_ASSETS) })
            }
            SettingsListSectionHeader("个性化")
            SettingsGroup {
                SettingsListRow(Icons.Outlined.Palette, "外观设置", "", onClick = { navigateTo(AppRoute.SKIN) })
            }
        }
    }

    if (showPerAppInformation) {
        AppAlertDialog(
            onDismissRequest = { showPerAppInformation = false },
            title = { Text(stringResource(R.string.per_app_inbound_information)) },
            text = { Text(stringResource(R.string.per_app_inbound_summary)) },
            confirmButton = {
                DialogAction(onClick = { showPerAppInformation = false }) {
                    Text(stringResource(R.string.per_app_inbound_ok))
                }
            }
        )
    }

    if (showRoutingInformation) {
        AppAlertDialog(
            onDismissRequest = { showRoutingInformation = false },
            title = { Text(stringResource(R.string.routing_rules_information)) },
            text = { Text(stringResource(R.string.routing_rules_summary)) },
            confirmButton = {
                DialogAction(onClick = { showRoutingInformation = false }) {
                    Text(stringResource(R.string.routing_rules_ok))
                }
            }
        )
    }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.extraLarge) {
        Column(content = content)
    }
}

@Composable
private fun SettingsInfoTrailingAction(
    contentDescription: String,
    onClick: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
