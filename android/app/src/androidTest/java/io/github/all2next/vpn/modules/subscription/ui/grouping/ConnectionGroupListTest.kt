package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.node.grouping.domain.buildRegionGroups
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionSettings
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeType
import io.github.all2next.vpn.shared.model.outboundTag
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    private var urlTestSelected: ConnectionGroup? = null
    private var selectedNode: Pair<ConnectionGroup, Node>? = null
    private var filterOpened = false

    private fun show(
        runtime: ConnectionRuntime? = null,
        settings: ConnectionSettings = ConnectionSettings(
            selectedGroup = japanKey,
            manualNodeIds = mapOf(japanKey.value to nodes[0].id)
        ),
        filtered: Boolean = false
    ) {
        compose.setContent {
            MaterialTheme {
                ConnectionGroupList(
                    groups = groups,
                    runtime = runtime,
                    settings = settings,
                    selectedGroupId = japanKey.value,
                    isLoading = false,
                    noSources = false,
                    filtered = filtered,
                    testing = false,
                    testingNodes = emptySet(),
                    results = emptyMap(),
                    requestedCountry = null,
                    reselectEvents = emptyFlow(),
                    bottomContentPadding = 0.dp,
                    onBack = {},
                    onFilter = { filterOpened = true },
                    onSelectGroup = { selectedGroup = it },
                    onUrlTestSelected = { urlTestSelected = it },
                    onNodeSelected = { group, node -> selectedNode = group to node },
                    onApply = {},
                    onTest = {}
                )
            }
        }
    }

    @Test fun regionHeaderHasNoUrlTestSwitchAndUrlTestIsTheFirstVirtualCard() {
        show()
        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("GLOBAL").assertDoesNotExist()
        compose.onNodeWithText("Selector").assertDoesNotExist()
        compose.onNodeWithText("自动选择").assertDoesNotExist()
        compose.onNodeWithContentDescription("切换日本 URLTest").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开日本").performClick()
        val urlTest = compose.onNode(hasText("URLTest") and hasClickAction())
        val firstNode = compose.onNode(hasText("线路 0") and isSelectable())
        urlTest.assertIsDisplayed()
        firstNode.assertIsDisplayed()
        val urlTestBounds = urlTest.getUnclippedBoundsInRoot()
        val firstNodeBounds = firstNode.getUnclippedBoundsInRoot()
        assertEquals(urlTestBounds.top, firstNodeBounds.top)
        assertTrue(urlTestBounds.left < firstNodeBounds.left)
        compose.onNodeWithContentDescription("来源").performClick()
        compose.runOnIdle { assertTrue(filterOpened) }
    }

    @Test fun urlTestAndNodeCardsUseDirectMutuallyExclusiveConnectionTargets() {
        show()
        compose.onNodeWithContentDescription("展开日本").performClick()
        compose.onNode(hasText("URLTest") and hasClickAction()).performClick()
        compose.runOnIdle {
            assertEquals(japanKey, urlTestSelected?.key)
            urlTestSelected = null
        }
        compose.onNode(hasText("线路 0") and isSelectable()).performClick()
        compose.runOnIdle {
            assertEquals(japanKey, selectedNode?.first?.key)
            assertEquals(nodes[0], selectedNode?.second)
        }
    }

    @Test fun liveAutomaticRuntimeShowsItsActualLeaf() {
        val japan = groups.single { it.key == japanKey }
        val pool = ConnectionPool.fromNodes(
            japanKey, "日本", japan.nodes, automatic = true, selectedNodeId = nodes[0].id
        )
        val runtime = ConnectionRuntime(
            pool,
            selectorTarget = "auto",
            automaticExit = nodes[0].outboundTag,
            delays = mapOf(nodes[0].outboundTag to 42)
        )
        show(runtime = runtime)
        compose.onNodeWithContentDescription("展开日本").performClick()
        compose.onNode(hasText("URLTest") and isSelectable())
            .assertIsSelected()
            .assertIsDisplayed()
        compose.onNode(hasText("自动 · 线路 0")).assertIsDisplayed()
        compose.onNodeWithText("42 ms").assertIsDisplayed()
        compose.onNode(hasText("线路 0") and isSelectable()).assertIsNotSelected()
    }
}
