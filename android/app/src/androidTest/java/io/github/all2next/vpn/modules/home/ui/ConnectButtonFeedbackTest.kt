package io.github.all2next.vpn.modules.home.ui

import android.os.SystemClock
import android.util.Log
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.VpnState
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectButtonFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun automaticSelectionShowsModeBeforeAnExitIsKnown() {
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard(
                    groupName = "测试分组",
                    automatic = true,
                    node = null,
                    onGroupClick = {},
                    onNodeClick = {},
                )
            }
        }
        compose.onNodeWithText("自动").assertIsDisplayed()
    }

    @Test fun automaticSelectionShowsModeWithActualExit() {
        val exit = Node("jp", "东京", NodeType.UNKNOWN, "192.0.2.1", 443, "", country = "JP")
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard("日本", true, exit, {}, {})
            }
        }
        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("自动 · ${exit.getRegionMarker()} 东京").assertIsDisplayed()
    }

    @Test fun selectionCardOnlyContainsGroupAndNodeRows() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard(
                    groupName = "测试分组",
                    automatic = false,
                    node = Node("test", "测试线路", NodeType.UNKNOWN, "192.0.2.1", 443, ""),
                    onGroupClick = { actions += "group" },
                    onNodeClick = { actions += "node" },
                )
            }
        }

        compose.onNodeWithText("分组").performClick()
        compose.onNodeWithText("节点").performClick()
        compose.runOnIdle { assertEquals(listOf("group", "node"), actions) }
    }

    @Test fun powerButtonUsesTheSingleConnectionAction() {
        val state = mutableStateOf(VpnState.DISCONNECTED)
        var requests = 0
        compose.setContent {
            MaterialTheme {
                HomeConnectionStatusCard(
                    vpnState = state.value,
                    connectedSince = null,
                    ip = HomeCurrentIp(),
                    ipDetectionEnabled = false,
                    onPowerClick = { requests++ },
                )
            }
        }

        compose.onNodeWithContentDescription("连接").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(1, requests)
            state.value = VpnState.CONNECTED
        }
        compose.onNodeWithContentDescription("断开连接").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(2, requests)
            state.value = VpnState.DISCONNECTING
        }
        compose.onNodeWithContentDescription("正在断开").assertExists()
    }

    @Test fun powerButtonStaysDisabledUntilALineIsAvailable() {
        compose.setContent {
            MaterialTheme {
                HomeConnectionStatusCard(
                    vpnState = VpnState.DISCONNECTED,
                    connectedSince = null,
                    ip = HomeCurrentIp(),
                    ipDetectionEnabled = false,
                    onPowerClick = {},
                    canConnect = false,
                )
            }
        }

        compose.onNodeWithContentDescription("连接").assertIsNotEnabled()
    }

    @Test fun touchDrawsPreparingOnTheFirstFramesWithConnectionStillPending() {
        lateinit var connection: ConnectionLifecycle
        val clicked = AtomicLong()
        val drawn = AtomicLong()
        compose.setContent {
            val scope = rememberCoroutineScope()
            connection = remember(scope) { ConnectionLifecycle(scope) }
            var state by rememberConnectionButtonState(connection.vpnState)
            val renderedState = state
            MaterialTheme {
                HomeConnectionStatusCard(
                    vpnState = renderedState,
                    connectedSince = null,
                    ip = HomeCurrentIp(),
                    ipDetectionEnabled = false,
                    onPowerClick = {
                        clicked.set(SystemClock.elapsedRealtimeNanos())
                        connection.beginPreparation()
                        state = connection.vpnState.value
                    },
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        if (renderedState == VpnState.PREPARING && clicked.get() > 0) {
                            drawn.compareAndSet(0, SystemClock.elapsedRealtimeNanos())
                        }
                    },
                )
            }
        }

        val samples = List(11) {
            compose.onNodeWithContentDescription("连接").performTouchInput { click() }
            val cancel = compose.onAllNodesWithContentDescription("取消连接")
            cancel.assertCountEquals(1)
            cancel[0].assertIsDisplayed().assertIsEnabled()
            compose.waitUntil(timeoutMillis = 2_000) { drawn.get() > 0 }
            val elapsedMs = (drawn.get() - clicked.get()) / 1_000_000.0
            compose.runOnIdle {
                connection.finishPreparation(connection.revision)
                clicked.set(0)
                drawn.set(0)
            }
            elapsedMs
        }
        val measured = samples.drop(1).sorted()
        Log.i("ConnectButtonFeedback", "Click to preparing draw (ms), warmup=${samples.first()}, measured=$measured")
        assertTrue("Preparing frame exceeded 100ms: $measured", measured.last() <= 100.0)
    }
}
