package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.node.grouping.domain.buildRegionGroups
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ConnectionGroupListTest {
    @get:Rule val compose = createComposeRule()

    private val nodes = List(12) {
        Node(
            "n$it", "线路 $it", NodeType.SOCKS, "example.org", 1080,
            "socks://example.org:1080", country = "JP"
        )
    }
    private val groups = buildRegionGroups(nodes)
    private val japanKey = NodeGroupKey.Region("JP")
    private var selectedGroup: ConnectionGroup? = null
    private var openedGroup: ConnectionGroup? = null
    private var openedNodeId: String? = null
    private var testedNodes: List<Node>? = null
    private var filterOpened = false

    private fun show(
        settings: ConnectionSettings = ConnectionSettings(
            selectedGroup = japanKey,
            selectedNodeId = nodes[0].id
        )
    ) {
        compose.setContent {
            MaterialTheme {
                ConnectionGroupList(
                    groups = groups,
                    runtime = null,
                    settings = settings,
                    isLoading = false,
                    noSources = false,
                    filtered = false,
                    testing = false,
                    reselectEvents = emptyFlow(),
                    bottomContentPadding = 0.dp,
                    onBack = {},
                    onFilter = { filterOpened = true },
                    onSelectGroup = { selectedGroup = it },
                    onOpenGroup = { group, nodeId ->
                        openedGroup = group
                        openedNodeId = nodeId
                    },
                    onTest = { testedNodes = it }
                )
            }
        }
    }

    @Test fun regionCardsReuseSourceCardTapAndLongPressActions() {
        show()
        compose.onNodeWithContentDescription("展开日本").assertDoesNotExist()
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction()).performClick()
        compose.runOnIdle {
            assertEquals(japanKey, selectedGroup?.key)
        }
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction())
            .performTouchInput { longClick() }
        compose.onNodeWithText("详情").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(japanKey, openedGroup?.key)
            assertNull(openedNodeId)
            assertEquals(12, openedGroup?.nodes?.size)
        }
    }

    @Test fun regionActionsLocateCurrentNodeAndTestWholeGroup() {
        show()
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction())
            .performTouchInput { longClick() }
        compose.onNodeWithText("定位当前节点").performClick()
        compose.runOnIdle {
            assertEquals(japanKey, openedGroup?.key)
            assertEquals(nodes[0].id, openedNodeId)
        }
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction())
            .performTouchInput { longClick() }
        compose.onNodeWithText("测速").performClick()
        compose.runOnIdle {
            assertEquals(nodes, testedNodes)
        }
    }

    @Test fun sharedCardShowsSelectionAndCurrentExitLikeNodeSourceCards() {
        show()
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction())
            .assertIsSelected()
            .assertIsDisplayed()
        compose.onNodeWithText("线路 0").assertIsDisplayed()
        compose.onNodeWithText("12 个节点").assertIsDisplayed()
        compose.onNode(hasText("🌐 全球") and hasClickAction()).assertIsNotSelected()
        compose.onNodeWithContentDescription("来源").performClick()
        compose.runOnIdle { assertEquals(true, filterOpened) }
    }

    @Test fun newGroupUsesUrlTestWithoutPreviewingFirstNode() {
        show(settings = ConnectionSettings(selectedGroup = japanKey))
        compose.onNodeWithText("线路 0").assertDoesNotExist()
        compose.onNodeWithText("自动选择").assertDoesNotExist()
        compose.onNode(hasText("🇯🇵 日本") and hasClickAction()).assertIsSelected()
    }
}
