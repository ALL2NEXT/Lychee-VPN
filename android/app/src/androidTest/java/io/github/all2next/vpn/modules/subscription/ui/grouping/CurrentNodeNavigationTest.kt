package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.all2next.vpn.modules.subscription.api.SubscriptionGroupNodeImportResult
import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.NodeGroupType
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CurrentNodeNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun scannedNodesRequireConfirmationAndUseExplicitTarget() {
        val text = "socks://example.org:1080"
        val scan = mutableStateOf<String?>(text)
        var imported: Pair<String, String>? = null
        compose.setContent {
            MaterialTheme {
                NodeImportDialog(
                    group = NodeGroupSummary("imported:target", "Local", NodeGroupType.WAREHOUSE, nodeCount = 0),
                    onImport = { id, input, done ->
                        imported = id to input
                        done(SubscriptionGroupNodeImportResult.IMPORTED, 1)
                    },
                    onScanQrCode = {},
                    scannedSubscriptionText = scan.value,
                    onScannedSubscriptionTextConsumed = { scan.value = null },
                    onClose = {}
                )
            }
        }
        compose.onNodeWithText("导入到 Local").assertIsDisplayed()
        compose.runOnIdle {
            assertNull(scan.value)
            assertNull(imported)
        }
        compose.onNodeWithText("导入").performClick()
        compose.runOnIdle { assertEquals("target" to text, imported) }
    }

    @Test fun clearsPreviousSearchAndFindsTargetAfterLoading() {
        val nodes = mutableStateOf(emptyList<Node>())
        val target = mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme {
                SubscriptionGroupingScreen(
                    nodes = nodes.value, selectedNodeId = "80",
                    targetNodeId = target.value, onTargetHandled = { target.value = null },
                    isTesting = false, testProgress = null, testResults = emptyMap(),
                    displayedTestStage = ManualGroupTestStage.TCPING, testingNodeIds = emptySet(),
                    nodeDisplaySettings = NodeDisplaySettings(), onStopTest = {},
                    onRunManualGroupTest = {}, onRunManualNodeTest = { _, _ -> },
                    onSortByTestResults = {}, onClearTestResults = { _, _ -> },
                    onNodeSelected = { error("Navigation should not connect") },
                    onBack = {}, reselectEvents = emptyFlow()
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("old filter")
        compose.runOnIdle { target.value = "80" }
        compose.runOnIdle {
            nodes.value = List(100) {
                Node("$it", "Route $it", NodeType.SOCKS, "example.org", 1080, "socks://example.org:1080")
            }
        }
        compose.onNodeWithText("Route 80").assertIsDisplayed()
        compose.runOnIdle { assertNull(target.value) }
    }
}
