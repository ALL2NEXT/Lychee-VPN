package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader

@Composable
internal fun CoreSettingsScreen(
    vpnInboundContent: @Composable () -> Unit,
    onBack: () -> Unit
) {
    AppScreenScaffold(
        title = "核心设置",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsListSectionHeader("VPN 入站")
            vpnInboundContent()

            SettingsListSectionHeader("内核信息")
            SettingsListRow(
                icon = Icons.Outlined.Memory,
                title = "sing-box",
                subtitle = "版本 ${BuildConfig.SING_BOX_CORE_VERSION}"
            )
            SettingsListRow(
                icon = Icons.Outlined.Memory,
                title = "Xray",
                subtitle = "版本 ${BuildConfig.XRAY_CORE_VERSION}"
            )
        }
    }
}
