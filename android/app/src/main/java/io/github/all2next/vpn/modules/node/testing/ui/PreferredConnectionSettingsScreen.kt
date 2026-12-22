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
            SettingsListSectionHeader("达标连接参数")
            Text(
                text = "延迟门槛按同地区最快线路计算：基准延迟 × 系数 + 容差，并限制在 160–550 ms。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SliderInput("最低下载带宽", draftSettings.minimumBandwidthMbps.toLong(), 1L..100L, " Mbps") { value ->
                persist { current -> current.copy(minimumBandwidthMbps = value.toInt()) }
            }
            SliderInput("延迟基准系数", draftSettings.latencyFactorPercent.toLong(), 100L..300L step 10L, "%") { value ->
                persist { current -> current.copy(latencyFactorPercent = value.toInt()) }
            }
            SliderInput("额外延迟容差", draftSettings.latencyMarginMs.toLong(), 0L..200L step 10L) { value ->
                persist { current -> current.copy(latencyMarginMs = value.toInt()) }
            }

            SettingsListSectionHeader("最优方案加权参数")
            Text(
                text = "最优方案综合 204 延迟与下载带宽评分。提高某项权重会增加该指标对线路排序的影响。",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SliderInput("延迟权重", draftSettings.latencyWeight.toLong(), 1L..100L, "") { value ->
                persist { current -> current.copy(latencyWeight = value.toInt()) }
            }
            SliderInput("下载带宽权重", draftSettings.bandwidthWeight.toLong(), 1L..100L, "") { value ->
                persist { current -> current.copy(bandwidthWeight = value.toInt()) }
            }
        }
    }
}
