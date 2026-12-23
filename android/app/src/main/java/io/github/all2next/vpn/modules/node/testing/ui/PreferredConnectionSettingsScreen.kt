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
            SettingsListSectionHeader("最优连接权重")
            Text(
                text = "连接方案测试全部线路，再按 TCPing 延迟、204 延迟和下载带宽评分排序。提高某项权重会增加该指标对线路排序的影响。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            NumericInput("TCPing 权重", draftSettings.tcpingWeight.toLong(), 1L..100L, "") { value ->
                persist { current -> current.copy(tcpingWeight = value.toInt()) }
            }
            NumericInput("204 延迟权重", draftSettings.urlTestWeight.toLong(), 1L..100L, "") { value ->
                persist { current -> current.copy(urlTestWeight = value.toInt()) }
            }
            NumericInput("下载带宽权重", draftSettings.bandwidthWeight.toLong(), 1L..100L, "") { value ->
                persist { current -> current.copy(bandwidthWeight = value.toInt()) }
            }
        }
    }
}
