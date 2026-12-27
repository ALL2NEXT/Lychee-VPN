package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test

class NetworkSettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun retiresIpFamilySectionAndKeepsSniffingHysteriaAndTimeout() {
        compose.setContent {
            MaterialTheme {
                NetworkSettingsScreen(
                    serviceRequestTimeoutFlow = MutableStateFlow(25_000L),
                    onServiceRequestTimeoutChanged = {},
                    hysteriaBandwidthContent = { Text("带宽控件") },
                    onBack = {}
                )
            }
        }

        compose.onNodeWithText("IP 协议").assertDoesNotExist()
        compose.onNodeWithText("IPv4").assertDoesNotExist()
        compose.onNodeWithText("IPv6").assertDoesNotExist()
        compose.onNodeWithText("优先").assertDoesNotExist()
        compose.onNodeWithText("双栈时可选择优先协议", substring = true).assertDoesNotExist()
        compose.onNodeWithText("嗅探").assertExists()
        compose.onNodeWithText("Hysteria 带宽").assertExists()
        compose.onNodeWithText("带宽控件").assertExists()
        compose.onNodeWithText("请求超时").assertExists()
    }
}
