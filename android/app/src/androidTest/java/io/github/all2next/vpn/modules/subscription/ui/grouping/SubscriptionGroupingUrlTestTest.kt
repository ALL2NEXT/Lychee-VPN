package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.all2next.vpn.shared.model.ManualGroupTestStage
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeDisplaySettings
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SubscriptionGroupingUrlTestTest {
    @get:Rule val compose = createComposeRule()

    private val node = Node(
        "jp-1", "线路 0", NodeType.SOCKS, "example.org", 1080,
        "socks://example.org:1080", country = "JP"
    )

    @Test fun primaryGroupUsesTheVirtualUrlTestCardWithoutEditDeleteActions() {
        var urlTestClicked = false
        compose.setContent {
            MaterialTheme {
                SubscriptionGroupingScreen(
                    nodes = listOf(node),
                    selectedNodeId = null,
                    targetNodeId = null,
                    onTargetHandled = {},
                    isTesting = false,
                    testProgress = null,
                    testResults = emptyMap(),
                    displayedTestStage = ManualGroupTestStage.URL_TEST,
                    testingNodeIds = emptySet(),
                    nodeDisplaySettings = NodeDisplaySettings(),
                    onStopTest = {},
                    onRunManualGroupTest = {},
                    onRunManualNodeTest = { _, _ -> },
                    onSortByTestResults = {},
                    onClearTestResults = { _, _ -> },
                    onNodeSelected = {},
                    onBack = {},
                    reselectEvents = emptyFlow(),
                    showBackNavigation = true,
                    urlTest = UrlTestCardState(
                        selected = true,
                        actualNodeName = "自动 · 线路 0",
                        delay = 42,
                        templateNode = node
                    ),
                    onUrlTestSelected = { urlTestClicked = true }
                )
            }
        }

        compose.onNode(hasText("URLTest") and hasClickAction()).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(urlTestClicked) }
        compose.onNodeWithText("自动 · 线路 0").assertIsDisplayed()
        compose.onNodeWithText("204 42 ms").assertIsDisplayed()
        compose.onAllNodes(isSelected()).assertCountEquals(1)
    }
}
