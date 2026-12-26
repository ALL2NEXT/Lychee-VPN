package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.node.grouping.domain.buildPolicyPool
import io.github.all2next.vpn.shared.model.*
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PolicyGroupListTest {
    @get:Rule val compose = createComposeRule()

    private val nodes = List(80) {
        Node(
            "n${it.toString().padStart(2, '0')}", "东京线路 $it", NodeType.SOCKS, "example.org", 1080,
            "socks://example.org:1080", country = "JP", urlTestLatency = 30 + it
        )
    }
    private val pool = buildPolicyPool(nodes)
    private var selected: Map<String, String>? = null
    private var measured: List<Node>? = null
    private var filterOpened = false
    private var unfolded: Set<String> = emptySet()

    private fun show(runtime: PolicyRuntime? = null, country: String? = null) {
        val settings = PolicySettings(saved = pool.path(GLOBAL_MANUAL, nodes[72].outboundTag))
        compose.setContent {
            MaterialTheme {
                PolicyGroupList(
                    available = pool, runtime = runtime, settings = settings, isLoading = false,
                    noSources = false, filtered = false, testing = false, testingNodes = emptySet(), results = emptyMap(),
                    requestedCountry = country, reselectEvents = emptyFlow(), bottomContentPadding = 0.dp,
                    onBack = {}, onFilter = { filterOpened = true }, onUnfoldedChange = { unfolded = it },
                    onSelect = { selected = it }, onApply = {}, onTest = { measured = it }
                )
            }
        }
    }

    private fun card(title: String) = compose.onNode(
        hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
    )

    @Test fun independentExpansionAndActionsDoNotNavigateOrSelectDuringTests() {
        show()
        card("东京线路 0").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开GLOBAL").performClick()
        compose.runOnIdle { assertTrue(GLOBAL_SELECTOR in unfolded) }
        card("全球手动选择").assertIsSelected()
        card("全球自动选择").performClick()
        compose.runOnIdle { assertEquals(mapOf(GLOBAL_SELECTOR to GLOBAL_AUTO), selected) }
        compose.onNodeWithContentDescription("展开全球自动选择").performClick()
        compose.runOnIdle { assertTrue(GLOBAL_AUTO in unfolded) }
        compose.onNodeWithContentDescription("收起GLOBAL").performClick()
        compose.onNodeWithContentDescription("收起全球自动选择").assertIsDisplayed()
        val first = card("东京线路 0").getUnclippedBoundsInRoot()
        val second = card("东京线路 1").getUnclippedBoundsInRoot()
        assertEquals(first.top, second.top)
        assertTrue(first.right < second.left)
        compose.onNodeWithContentDescription("测速全球自动选择").performClick()
        compose.runOnIdle { assertEquals(nodes, measured) }
        compose.onNodeWithContentDescription("测速 东京线路 0").performClick()
        compose.runOnIdle {
            assertEquals(listOf(nodes[0]), measured)
            assertEquals(mapOf(GLOBAL_SELECTOR to GLOBAL_AUTO), selected)
        }
        card("东京线路 1").performClick()
        compose.runOnIdle { assertEquals(pool.path(GLOBAL_MANUAL, nodes[1].outboundTag), selected) }
        compose.onNodeWithContentDescription("选择参与策略组的仓库源").performClick()
        compose.runOnIdle { assertTrue(filterOpened) }
    }

    @Test fun locateRevealsSelectedRowAfterSearchAndKeepsHeaderAvailable() {
        show()
        compose.onNodeWithContentDescription("展开全球手动选择").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("东京线路 1")
        compose.onNodeWithContentDescription("测速全球手动选择").performClick()
        compose.runOnIdle { assertEquals(nodes.filter { it.name.startsWith("东京线路 1") }, measured) }
        compose.onNodeWithContentDescription("定位全球手动选择当前成员").performClick()
        card("东京线路 72").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("收起全球手动选择").performClick()
        compose.onNodeWithContentDescription("展开全球手动选择").assertIsDisplayed()
        card("东京线路 72").assertDoesNotExist()
        compose.runOnIdle { assertNull(selected) }
    }

    @Test fun incomingCountryOpensInPlaceAndLiveUrlTestChoiceCanBeLocated() {
        val member = nodes[70].outboundTag
        val live = PolicyRuntime(
            pool, pool.defaults(emptyMap()), mapOf("policy-country-JP-auto" to member), mapOf(member to 625)
        )
        show(live, country = "JP")
        compose.onNodeWithContentDescription("收起日本").performClick()
        compose.onNodeWithContentDescription("展开日本自动选择").performClick()
        compose.onNodeWithContentDescription("定位日本自动选择当前成员").performClick()
        card("东京线路 70").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("625 ms").assertIsDisplayed()
        card("东京线路 71").performClick()
        compose.runOnIdle {
            assertEquals(mapOf("policy-country-JP" to nodes[71].outboundTag), selected)
        }
        card("东京线路 70").assertIsSelected()
    }
}
