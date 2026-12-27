package io.github.all2next.vpn.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import io.github.all2next.vpn.modules.node.data.NodeSelectionPreferences
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.all2next.vpn.core.database.AppDatabase
import io.github.all2next.vpn.core.platform.network.NetworkUtils
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.modules.connection.api.isVpnRunning
import io.github.all2next.vpn.modules.connection.session.ServiceManager
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityConnectionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val dao get() = AppDatabase.getInstance(context).nodeDao()

    @Before fun openOfflineHomeOnCleanEmulator() {
        assumeTrue("Run system-permission and network tests on an isolated emulator", Build.HARDWARE == "ranchu")
        val automation = instrumentation.uiAutomation
        val accessibility = automation.serviceInfo
        accessibility.flags = accessibility.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = accessibility
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("仅本地使用").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("连接").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("仅本地使用").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("仅本地使用").performClick()
        }
        waitForPowerButton("连接")
        assertTrue("The emulator must use a clean test database", runBlocking(Dispatchers.IO) { dao.getAllNodes().first().isEmpty() })
    }

    @Test fun connectionPowerButtonRequiresASelectedNode() {
        compose.onNodeWithContentDescription("连接").assertIsNotEnabled()
        compose.onNodeWithText("未选择线路").assertIsDisplayed()
        assertEquals(VpnState.DISCONNECTED, ServiceManager.connection.vpnState.value)
    }

    @Test fun offlineFeedbackOffersRetryAndLeavesTheServiceIdle() = withNode(validNode) {
        try {
            shell("svc data disable")
            shell("svc wifi disable")
            compose.waitUntil(timeoutMillis = 15_000) { NetworkUtils.physicalNetwork(context) == null }
            tapConnect()
            waitForText(ConnectionProblem.NO_NETWORK.message)
            compose.onNodeWithText("重试").assertIsDisplayed()
            assertFalse(isVpnRunning())
        } finally {
            shell("svc wifi enable")
            shell("svc data enable")
        }
        compose.waitUntil(timeoutMillis = 15_000) { NetworkUtils.physicalNetwork(context) != null }
    }

    @Test fun kernelPreparationFailureReportsAReasonAndReturnsToIdle() = withNode(
        validNode.copy(type = NodeType.UNKNOWN, rawLink = "unsupported://192.0.2.10:1080")
    ) {
        shell("appops set ${context.packageName} ACTIVATE_VPN allow")
        val needsPermission = VpnService.prepare(context) != null
        tapConnect()
        if (needsPermission) clickVpnPermission(allow = true)
        compose.waitUntil(timeoutMillis = 18_000) { ServiceManager.connection.feedback.value != null }
        assertEquals(ConnectionProblem.CORE_INIT_FAILED, ServiceManager.connection.feedback.value?.problem)
        waitForText(ConnectionProblem.CORE_INIT_FAILED.message)
        waitForPowerButton("连接")
        assertFalse(isVpnRunning())
    }

    @Test fun vpnDenialThenRetryAndNotificationDenialAllowReconnectAndNormalDisconnect() = withNode(validNode) {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        shell("appops set ${context.packageName} ACTIVATE_VPN default")
        assertNotNull(VpnService.prepare(context))
        tapConnect()
        clickVpnPermission(allow = false)
        waitForText(ConnectionProblem.PERMISSION_DENIED.message)
        waitForPowerButton("连接")
        compose.onNodeWithText("重试").performClick()
        clickVpnPermission(allow = true)
        clickSystemButton(
            "com.google.android.permissioncontroller:id/permission_deny_button",
            "com.android.permissioncontroller:id/permission_deny_button",
            labels = listOf("Don't allow", "Don’t allow", "不允许")
        )
        waitForPowerButton("断开连接")
        assertTrue(isVpnRunning())
        assertEquals(PackageManager.PERMISSION_DENIED, ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS))

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertTrue(isVpnRunning())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.activityRule.scenario.recreate()
        waitForPowerButton("断开连接")

        compose.onNodeWithContentDescription("断开连接").performTouchInput { click() }
        waitForPowerButton("连接")
        waitForAppWindow()
        assertFalse(isVpnRunning())
        tapConnect()
        waitForPowerButton("断开连接")
        waitForAppWindow()
        assertTrue(isVpnRunning())
        compose.onNodeWithContentDescription("断开连接").performTouchInput { click() }
        waitForPowerButton("连接")
        assertFalse(isVpnRunning())
    }

    private fun tapConnect() = compose.onNodeWithContentDescription("连接").performTouchInput { click() }

    private fun waitForPowerButton(description: String) {
        compose.waitUntil(timeoutMillis = 18_000) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
        val buttons = compose.onAllNodesWithContentDescription(description)
        buttons.assertCountEquals(1)
        buttons[0].assertIsDisplayed()
    }

    private fun waitForText(text: String) {
        compose.waitUntil(timeoutMillis = 18_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun withNode(node: Node, test: () -> Unit) {
        val preferences = NodeSelectionPreferences(context)
        runBlocking(Dispatchers.IO) {
            dao.insertNode(node)
            preferences.setSelectedNodeId(node.id)
        }
        try {
            compose.waitUntil(timeoutMillis = 10_000) {
                compose.onAllNodesWithText("未选择线路").fetchSemanticsNodes().isEmpty()
            }
            test()
        } finally {
            val connection = ServiceManager.connection
            instrumentation.runOnMainSync { connection.stopConnection() }
            compose.waitUntil(timeoutMillis = 18_000) { connection.vpnState.value == VpnState.DISCONNECTED }
            runBlocking(Dispatchers.IO) {
                preferences.setSelectedNodeId(null)
                dao.deleteNodeById(node.id)
            }
        }
    }

    private fun clickVpnPermission(allow: Boolean) {
        if (allow) clickSystemButton("android:id/button1", labels = listOf("OK", "确定", "允许"))
        else clickSystemButton("android:id/button2", labels = listOf("Cancel", "取消"))
    }

    private fun clickSystemButton(vararg viewIds: String, labels: List<String>) {
        val timeout = SystemClock.uptimeMillis() + 30_000L
        val automation = instrumentation.uiAutomation
        while (SystemClock.uptimeMillis() < timeout) {
            val windows = listOfNotNull(automation.rootInActiveWindow) + automation.windows.mapNotNull { it.root }
            if (windows.filterNot { it.packageName == context.packageName }.any { window ->
                val byId = viewIds.flatMap(window::findAccessibilityNodeInfosByViewId)
                val byLabel = labels.flatMap { label ->
                    window.findAccessibilityNodeInfosByText(label).filter { it.text?.toString().equals(label, ignoreCase = true) }
                }
                (byId + byLabel).any { it.performAction(ACTION_CLICK) || it.parent?.performAction(ACTION_CLICK) == true }
            }) return
            SystemClock.sleep(30)
        }
        fail("System dialog button was not found (${viewIds.joinToString()}, ${labels.joinToString()})")
    }

    private fun waitForAppWindow() {
        compose.waitUntil(timeoutMillis = 3_000) {
            instrumentation.uiAutomation.rootInActiveWindow?.packageName == context.packageName
        }
    }

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
    }

    private val validNode = Node(
        "connection-integration-fixture", "Connection test", NodeType.SOCKS, "192.0.2.10", 1080,
        "socks5://192.0.2.10:1080", source = NodeSource.LOCAL_GROUP
    )
}
