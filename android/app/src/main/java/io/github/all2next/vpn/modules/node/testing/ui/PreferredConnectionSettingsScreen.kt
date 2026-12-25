package io.github.all2next.vpn.modules.node.testing.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.PreferredConnectionLimits
import io.github.all2next.vpn.shared.model.PreferredConnectionSettings
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.flow.StateFlow

@Composable
fun PreferredConnectionSettingsScreen(
    settingsFlow: StateFlow<PreferredConnectionSettings>,
    onSettingsChanged: (PreferredConnectionSettings) -> Unit,
    onBack: () -> Unit
) {
    val settings by settingsFlow.collectAsStateWithLifecycle()
    var draftSettings by remember(settings) { mutableStateOf(settings) }
    fun persist(update: (PreferredConnectionSettings) -> PreferredConnectionSettings) {
        val updated = update(draftSettings)
        draftSettings = updated
        onSettingsChanged(updated)
    }
    AppScreenScaffold(
        title = "优选连接设置",
        contentPadding = PaddingValues(0.dp),
        onBack = onBack
    ) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            SettingsListSectionHeader("达标标准")
            Text(
                text = "TCPing 排除超时线路并按延迟排序 → 204 排除超时线路并按延迟排序 → 依次测下载带宽，达到最低下载带宽即连接；全部不达标时连接带宽最高的一条。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            NumericInput(
                "最低下载带宽",
                draftSettings.minBandwidthMbps.toLong(),
                PreferredConnectionLimits.minBandwidthMbps.first.toLong()..PreferredConnectionLimits.minBandwidthMbps.last.toLong(),
                " Mbps"
            ) { value ->
                persist { current -> current.copy(minBandwidthMbps = value.toInt()) }
            }
        }
    }
}
