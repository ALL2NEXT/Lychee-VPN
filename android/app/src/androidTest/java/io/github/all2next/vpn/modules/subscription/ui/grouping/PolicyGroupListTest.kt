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

    private fun show(
        runtime: PolicyRuntime? = null,
        country: String? = null,
        available: PolicyPool = pool,
        settings: PolicySettings = PolicySettings(saved = pool.path(GLOBAL_MANUAL, nodes[72].outboundTag)),
        filtered: Boolean = false,
    ) {
        compose.setContent {
            MaterialTheme {
                PolicyGroupList(
                    available = available, runtime = runtime, settings = settings, isLoading = false,
                    noSources = false, filtered = filtered, testing = false, testingNodes = emptySet(), results = emptyMap(),
                    requestedCountry = country, reselectEvents = emptyFlow(), bottomContentPadding = 0.dp,
                    onBack = {}, onFilter = { filterOpened = true }, onUnfoldedChange = { unfolded = it },
                    onSelect = { selected = it }, onApply = {}, onTest = { measured = it }
                )
            }
        }
    }

    @Test fun sourceChangesAppearImmediatelyBeforeTheRunningCoreMarksThemPending() {
        val hongKong = Node(
            "hk", "香港线路", NodeType.SOCKS, "hk.example.org", 1080,
            "socks://hk.example.org:1080", country = "HK"
        )
        val updated = buildPolicyPool(nodes + hongKong)
        val loaded = buildPolicyPool(nodes)
        val runtime = PolicyRuntime(loaded, emptyMap(), emptyMap(), emptyMap())

        show(runtime = runtime, available = updated, settings = PolicySettings())

        compose.onNodeWithText("中国香港").assertExists()
        compose.onNodeWithText("日本").assertExists()
    }

    @Test fun sourceActionUsesSourceLabelAndShowsFilteredState() {
        show(filtered = true)

        compose.onNodeWithText("地区").assertIsDisplayed()
        compose.onNodeWithContentDescription("来源，已筛选").assertExists().performClick()
        compose.runOnIdle { assertTrue(filterOpened) }
    }

    @Test fun emptySearchUsesRegionTerminology() {
        show()

        compose.onNode(hasSetTextAction()).performTextInput("不存在")

        compose.onNodeWithText("没有匹配的地区或节点").assertIsDisplayed()
    }

    private fun card(title: String) = compose.onNode(
        hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
    )

    @Test fun mergedGlobalKeepsGroupAndNodeSelectionWithExpansion() {
        show()
        compose.onNodeWithText("GLOBAL").assertDoesNotExist()
        compose.onNodeWithText("Selector").assertDoesNotExist()
        compose.onNodeWithText("URLTest").assertDoesNotExist()
        card("东京线路 0").assertDoesNotExist()
        compose.onNodeWithContentDescription("当前策略").assertIsDisplayed()
        compose.onNodeWithText("全球手动选择").assertDoesNotExist()
        compose.onNodeWithText("全球").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(pool.path(GLOBAL_SELECTOR, GLOBAL_MANUAL), selected)
            selected = null
        }
        compose.onNodeWithContentDescription("展开全球").performClick()
        compose.runOnIdle {
            assertTrue(GLOBAL_MANUAL in unfolded)
            assertNull(selected)
        }
        compose.onNodeWithContentDescription("收起全球").assertIsDisplayed()
        val auto = card("全球自动选择").getUnclippedBoundsInRoot()
        val first = card("东京线路 0").getUnclippedBoundsInRoot()
        assertEquals(auto.top, first.top)
        assertTrue(auto.right < first.left)
        compose.onNodeWithContentDescription("测速全球").performClick()
        compose.runOnIdle { assertEquals(nodes, measured) }
        compose.onNodeWithContentDescription("测速 全球自动选择").performClick()
        compose.runOnIdle { assertEquals(nodes, measured) }
        compose.onNodeWithContentDescription("测速 东京线路 0").performClick()
        compose.runOnIdle {
            assertEquals(listOf(nodes[0]), measured)
        }
        card("全球自动选择").performClick()
        compose.runOnIdle { assertEquals(pool.path(GLOBAL_MANUAL, GLOBAL_AUTO), selected) }
        card("东京线路 1").performClick()
        compose.runOnIdle { assertEquals(pool.path(GLOBAL_MANUAL, nodes[1].outboundTag), selected) }
        compose.onNodeWithContentDescription("收起全球").performClick()
        compose.runOnIdle { assertFalse(GLOBAL_MANUAL in unfolded) }
        compose.onNodeWithContentDescription("来源").performClick()
        compose.runOnIdle { assertTrue(filterOpened) }
    }

    @Test fun locateRevealsSelectedRowAfterSearchAndKeepsHeaderAvailable() {
        show()
        compose.onNodeWithContentDescription("展开全球").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("东京线路 1")
        compose.onNodeWithContentDescription("测速全球").performClick()
        compose.runOnIdle { assertEquals(nodes.filter { it.name.startsWith("东京线路 1") }, measured) }
        compose.onNodeWithContentDescription("定位全球当前成员").performClick()
        card("东京线路 72").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("收起全球").performClick()
        compose.onNodeWithContentDescription("展开全球").assertIsDisplayed()
        card("东京线路 72").assertDoesNotExist()
        compose.runOnIdle { assertNull(selected) }
    }

    @Test fun tappingCountryHeaderResetsManualPickAndArrowOnlyExpands() {
        val japan = "policy-country-JP"
        val previous = pool.path(japan, nodes[6].outboundTag)
        show(PolicyRuntime(pool, previous, emptyMap(), emptyMap()))
        val auto = mapOf(japan to "$japan-auto", GLOBAL_SELECTOR to japan)
        compose.onNodeWithText("日本").assertIsDisplayed().performClick()
        compose.onNodeWithText("东京线路 6").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(auto, selected)
            assertTrue(unfolded.isEmpty())
            selected = null
        }
        compose.onNodeWithContentDescription("展开日本").performClick()
        compose.runOnIdle {
            assertTrue(japan in unfolded)
            assertNull(selected)
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToKey(japan)
        compose.onNodeWithText("URLTest").assertDoesNotExist()
        card("日本自动选择").assertIsDisplayed().assertIsNotSelected().performClick()
        compose.runOnIdle { assertEquals(auto, selected) }
        card("东京线路 0").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(pool.path(japan, nodes[0].outboundTag), selected) }
    }

    @Test fun incomingCountryOpensInPlaceAndLiveUrlTestChoiceCanBeLocated() {
        val member = nodes[70].outboundTag
        val japan = "policy-country-JP"
        val live = PolicyRuntime(
            pool, pool.defaults(pool.path(GLOBAL_SELECTOR, japan)), mapOf("$japan-auto" to member), mapOf(member to 625)
        )
        show(live, country = "JP")
        card("日本自动选择").assertIsSelected()
        compose.onNodeWithContentDescription("定位日本当前成员").performClick()
        card("东京线路 70").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithText("625 ms").assertIsDisplayed()
        card("东京线路 71").performClick()
        compose.runOnIdle {
            assertEquals(mapOf(japan to nodes[71].outboundTag, GLOBAL_SELECTOR to japan), selected)
        }
        card("东京线路 71").assertIsNotSelected()
    }

    @Test fun liveGlobalAutomaticExitIsShownAndLocatedInsideMergedGroup() {
        val member = nodes[70].outboundTag
        val live = PolicyRuntime(
            pool, pool.defaults(pool.path(GLOBAL_SELECTOR, GLOBAL_MANUAL)),
            mapOf(GLOBAL_AUTO to member), mapOf(member to 625)
        )
        show(live, settings = PolicySettings(unfolded = setOf(GLOBAL_MANUAL)))

        compose.onNodeWithText("全球").assertIsDisplayed()
        compose.onNodeWithText("自动选择 · 东京线路 70").assertIsDisplayed()
        card("全球自动选择").assertIsSelected()
        compose.onNodeWithContentDescription("定位全球当前成员").performClick()
        card("东京线路 70").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithText("625 ms").assertIsDisplayed()
    }
}
