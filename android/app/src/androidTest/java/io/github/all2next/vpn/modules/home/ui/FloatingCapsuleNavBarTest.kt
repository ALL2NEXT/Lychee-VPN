package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.cancel
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FloatingCapsuleNavBarTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun realTouchCanReturnHomeAfterChangingTabsAndReselectOnlyReselects() {
        val selectedIndex = mutableIntStateOf(0)
        val selections = mutableListOf<Int>()
        val reselections = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    FloatingCapsuleNavBar(
                        items = testItems,
                        selectedIndex = selectedIndex.intValue,
                        onSelect = { index ->
                            selections += index
                            selectedIndex.intValue = index
                        },
                        onReselect = reselections::add,
                        hazeState = null
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("地区组").performTouchInput { click() }
        compose.onNodeWithContentDescription("首页").performTouchInput { click() }
        compose.onNodeWithContentDescription("首页").performTouchInput { click() }

        compose.runOnIdle {
            assertEquals(0, selectedIndex.intValue)
            assertEquals(listOf(1, 0), selections)
            assertEquals(listOf(0), reselections)
        }
    }

    @Test
    fun cancelledHorizontalDragDoesNotSelectPreviewedTab() {
        val selectedIndex = mutableIntStateOf(0)
        val selections = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    FloatingCapsuleNavBar(
                        items = testItems,
                        selectedIndex = selectedIndex.intValue,
                        onSelect = { index ->
                            selections += index
                            selectedIndex.intValue = index
                        },
                        onReselect = {},
                        hazeState = null
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("首页").performTouchInput {
            down(center)
            moveBy(Offset(x = 180f, y = 0f))
            cancel()
        }

        compose.runOnIdle {
            assertEquals(0, selectedIndex.intValue)
            assertEquals(emptyList<Int>(), selections)
        }
    }

    @Test
    fun changingGlassModeKeepsTheSelectedTabAndNavigationCallbacks() {
        val selectedIndex = mutableIntStateOf(0)
        val liquidGlassEnabled = mutableStateOf(false)
        val selections = mutableListOf<Int>()
        compose.setContent {
            MaterialTheme {
                val hazeState = if (liquidGlassEnabled.value) rememberHazeState() else null
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(hazeState?.let { Modifier.hazeSource(it) } ?: Modifier)
                            .background(Color(0xFF778899))
                    )
                    FloatingCapsuleNavBar(
                        items = testItems,
                        selectedIndex = selectedIndex.intValue,
                        onSelect = { index ->
                            selections += index
                            selectedIndex.intValue = index
                        },
                        onReselect = {},
                        hazeState = hazeState
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("地区组").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, selectedIndex.intValue)
            liquidGlassEnabled.value = true
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, selectedIndex.intValue) }
        compose.onNodeWithContentDescription("首页").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(0, selectedIndex.intValue)
            assertEquals(listOf(1, 0), selections)
        }
    }

    @Test
    fun navigationBackgroundMatchesOuterCapsuleInBothRenderModes() {
        val liquidGlassEnabled = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                val hazeState = if (liquidGlassEnabled.value) rememberHazeState() else null
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(hazeState?.let { Modifier.hazeSource(it) } ?: Modifier)
                            .background(Color(0xFF778899))
                    )
                    FloatingCapsuleNavBar(
                        items = testItems,
                        selectedIndex = 0,
                        onSelect = {},
                        onReselect = {},
                        hazeState = hazeState
                    )
                }
            }
        }

        assertBackgroundMatchesContainerBounds()
        compose.runOnIdle { liquidGlassEnabled.value = true }
        compose.waitForIdle()
        assertBackgroundMatchesContainerBounds()
    }

    @Test
    fun draggedLensSnapsFromTheLastFingerPositionWithoutReturningToItsStart() {
        val selectedIndex = mutableIntStateOf(0)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    FloatingCapsuleNavBar(
                        items = testItems,
                        selectedIndex = selectedIndex.intValue,
                        onSelect = { selectedIndex.intValue = it },
                        onReselect = {},
                        hazeState = null
                    )
                }
            }
        }
        compose.waitForIdle()

        dragAndAssertContinuousSnap(
            startLabel = "首页",
            intermediateFromLabel = "仓库源",
            intermediateToLabel = "我的",
            fraction = 0.82f,
            expectedSelection = 3,
            selectedIndex = selectedIndex
        )
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        dragAndAssertContinuousSnap(
            startLabel = "我的",
            intermediateFromLabel = "首页",
            intermediateToLabel = "地区组",
            fraction = 0.18f,
            expectedSelection = 0,
            selectedIndex = selectedIndex
        )
    }

    private fun assertBackgroundMatchesContainerBounds() {
        val container = compose.onNodeWithTag("capsule-navigation-container")
            .fetchSemanticsNode().boundsInRoot
        val background = compose.onNodeWithTag("capsule-navigation-background")
            .fetchSemanticsNode().boundsInRoot
        assertRectEquals(container, background)
    }

    private fun assertRectEquals(expected: Rect, actual: Rect) {
        assertEquals(expected.left, actual.left, 0.5f)
        assertEquals(expected.top, actual.top, 0.5f)
        assertEquals(expected.right, actual.right, 0.5f)
        assertEquals(expected.bottom, actual.bottom, 0.5f)
    }

    private fun dragAndAssertContinuousSnap(
        startLabel: String,
        intermediateFromLabel: String,
        intermediateToLabel: String,
        fraction: Float,
        expectedSelection: Int,
        selectedIndex: androidx.compose.runtime.MutableIntState
    ) {
        val startNode = compose.onNodeWithContentDescription(startLabel)
        val startCenter = startNode.fetchSemanticsNode().boundsInRoot.center
        val fromCenter = compose.onNodeWithContentDescription(intermediateFromLabel)
            .fetchSemanticsNode().boundsInRoot.center
        val toCenter = compose.onNodeWithContentDescription(intermediateToLabel)
            .fetchSemanticsNode().boundsInRoot.center
        val dragX = fromCenter.x + (toCenter.x - fromCenter.x) * fraction
        val lens = compose.onNodeWithTag("capsule-navigation-lens")
        val beforeDrag = lens.fetchSemanticsNode().boundsInRoot.center.x

        startNode.performTouchInput {
            down(center)
            moveTo(Offset(x = center.x + dragX - startCenter.x, y = center.y))
            up()
        }
        compose.runOnIdle { assertEquals(expectedSelection, selectedIndex.intValue) }
        compose.waitForIdle()
        val afterRelease = lens.fetchSemanticsNode().boundsInRoot.center.x
        assertTrue("drag must move the capsule", kotlin.math.abs(afterRelease - beforeDrag) > 24f)
        assertTrue(
            "release must continue from the finger position, not the old selected tab",
            kotlin.math.abs(dragX - afterRelease) < 24f
        )
    }

    private companion object {
        val testItems = listOf(
            CapsuleNavItem("首页", Icons.Rounded.Home, Icons.Outlined.Home),
            CapsuleNavItem("地区组", Icons.Rounded.Public, Icons.Outlined.Public),
            CapsuleNavItem("仓库源", Icons.Rounded.Subscriptions, Icons.Outlined.Subscriptions),
            CapsuleNavItem("我的", Icons.Rounded.Contacts, Icons.Outlined.Contacts)
        )
    }
}
