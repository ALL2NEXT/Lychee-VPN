package io.github.all2next.vpn.modules.home.ui

import io.github.all2next.vpn.shared.model.AutoSelectionPlan
import android.os.SystemClock
import android.util.Log
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.all2next.vpn.modules.connection.session.ConnectionLifecycle
import io.github.all2next.vpn.shared.model.VpnState
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectButtonFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun preferredConnectionWaitsForAnExplicitPlan() {
        val selected = mutableListOf<AutoSelectionPlan>()
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard(
                    name = "测试分组", groupType = "地区组", node = null,
                    vpnState = VpnState.DISCONNECTED, autoSelecting = false, running = false,
                    onPreferred = { selected.add(it) }, onDirect = { error("Unexpected direct connection") },
                    onCancelSelection = {}, onCancelConnection = {}, onDisconnect = {},
                    onGroupSwitchClick = {}, onNodeClick = {}
                )
            }
        }
        compose.onNodeWithText("优选连接").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(selected.isEmpty()) }
        for (plan in AutoSelectionPlan.entries) {
            compose.onNodeWithText("优选连接").performClick()
            compose.onNodeWithText(plan.title).performClick()
            compose.runOnIdle { org.junit.Assert.assertEquals(plan, selected.last()) }
        }
        compose.runOnIdle { org.junit.Assert.assertEquals(AutoSelectionPlan.entries.toList(), selected) }
        compose.onNodeWithText("优选连接").performClick()
        compose.onNodeWithText("按默认方案连接").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(AutoSelectionPlan.QUALIFIED, selected.last()) }
    }

    @Test fun navigationRemainsAvailableDuringSelectionAndConnectionChanges() {
        val actions = mutableListOf<String>()
        val state = androidx.compose.runtime.mutableStateOf(VpnState.DISCONNECTED)
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard(
                    name = "测试分组", groupType = "地区组", node = null,
                    vpnState = state.value, autoSelecting = state.value == VpnState.DISCONNECTED, running = true,
                    onPreferred = {}, onCancelSelection = { actions.add("cancel") }, onCancelConnection = {},
                    onDisconnect = {}, onGroupSwitchClick = { actions.add("group") },
                    onNodeClick = { actions.add("node") }, onDirect = {}
                )
            }
        }
        for (vpn in VpnState.entries) {
            compose.runOnIdle { state.value = vpn }
            compose.onNodeWithText("分组").assertIsEnabled().performClick()
            compose.onNodeWithText(if (vpn == VpnState.CONNECTED) "当前线路" else "线路")
                .assertIsEnabled().performClick()
            compose.runOnIdle {
                org.junit.Assert.assertEquals(listOf("group", "node"), actions)
                actions.clear()
            }
        }
    }

    @Test fun nodeTestAllowsSelectionAndDirectConnection() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                HomeSelectionCard(
                    name = "测试分组", groupType = "地区组",
                    node = Node("test", "测试线路", NodeType.UNKNOWN, "192.0.2.1", 443, ""),
                    vpnState = VpnState.DISCONNECTED, autoSelecting = false, running = true,
                    onPreferred = {}, onCancelSelection = {}, onCancelConnection = {},
                    onDisconnect = {}, onGroupSwitchClick = { actions.add("group") },
                    onNodeClick = { actions.add("node") }, onDirect = { actions.add("direct") }
                )
            }
        }
        compose.onNodeWithText("优选连接").assertIsNotEnabled()
        compose.onNodeWithText("分组").assertIsEnabled().performClick()
        compose.onNodeWithText("线路").assertIsEnabled().performClick()
        compose.onNodeWithText("直接连接").assertIsEnabled().performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(listOf("group", "node", "direct"), actions) }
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
                HomeSelectionCard(
                    name = "测试组", groupType = "地区组",
                    node = Node("test", "测试线路", NodeType.UNKNOWN, "192.0.2.1", 443, ""),
                    vpnState = renderedState, autoSelecting = false, running = false,
                    onPreferred = {}, onCancelSelection = {}, onCancelConnection = {},
                    onDisconnect = {}, onGroupSwitchClick = {}, onNodeClick = {},
                    onDirect = {
                        clicked.set(SystemClock.elapsedRealtimeNanos())
                        connection.beginPreparation()
                        state = connection.vpnState.value
                    },
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        if (renderedState == VpnState.PREPARING && clicked.get() > 0) {
                            drawn.compareAndSet(0, SystemClock.elapsedRealtimeNanos())
                        }
                    }
                )
            }
        }

        val samples = List(11) {
            compose.onNodeWithText("直接连接").performTouchInput { click() }
            compose.onAllNodesWithText("准备连接").assertCountEquals(0)
            val cancel = compose.onAllNodesWithText("取消连接")
            cancel.assertCountEquals(2)
            repeat(2) { cancel[it].assertIsDisplayed().assertIsEnabled() }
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
