package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader

@Composable
internal fun RoutingConnectionSettings() {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsListSectionHeader("嗅探")
        Text(
            text = "• 识别 HTTP、TLS、QUIC 等流量的目标域名信息，嗅探结果用于恢复目标信息并参与路由规则匹配。",
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
