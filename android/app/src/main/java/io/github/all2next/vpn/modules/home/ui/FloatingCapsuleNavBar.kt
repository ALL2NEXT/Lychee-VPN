package io.github.all2next.vpn.modules.home.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import io.github.all2next.vpn.shared.ui.theme.MonetThemeOverlay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class CapsuleNavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    @param:DrawableRes val iconPainterRes: Int? = null
)

internal val CapsuleNavigationBarHeight = 64.dp
internal val CapsuleNavigationMaxWidth = 420.dp
internal val CapsuleNavigationHorizontalMargin = 24.dp
internal val CapsuleNavigationVerticalMargin = 10.dp

@Composable
internal fun FloatingCapsuleNavBar(
    items: List<CapsuleNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val validSelectedIndex = selectedIndex.coerceIn(items.indices)
    val currentSelectedIndex by rememberUpdatedState(validSelectedIndex)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnReselect by rememberUpdatedState(onReselect)
    val scale = remember { Animatable(1f) }
    val lensPosition = remember { Animatable(validSelectedIndex.toFloat()) }
    var dragLensPosition by remember { mutableFloatStateOf(validSelectedIndex.toFloat()) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val viewConfiguration = LocalViewConfiguration.current
    var isDragging by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableIntStateOf(validSelectedIndex) }
    var scaleAnimation by remember { mutableStateOf<Job?>(null) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp)
    val measuredLabelWidths = remember(items, labelStyle, density, textMeasurer) {
        items.map { item ->
            with(density) {
                textMeasurer.measure(
                    text = AnnotatedString(item.label),
                    style = labelStyle,
                    maxLines = 1,
                    softWrap = false
                ).size.width.toDp()
            }
        }
    }

    LaunchedEffect(validSelectedIndex, isDragging) {
        if (!isDragging) {
            previewIndex = validSelectedIndex
            lensPosition.animateTo(
                validSelectedIndex.toFloat(),
                spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = CapsuleNavigationMaxWidth)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(34.dp)
        val horizontalInset = 4.dp
        val gap = 2.dp
        val trackWidth = (maxWidth - horizontalInset * 2 - gap * (items.size - 1))
            .coerceAtLeast(0.dp)
        val desiredWidths = measuredLabelWidths.map { it + 16.dp }
        val desiredTotal = desiredWidths.fold(0.dp) { total, width -> total + width } +
            gap * (items.size - 1)
        val slotWidths = if (desiredTotal <= maxWidth - horizontalInset * 2) {
            val extraPerItem = (maxWidth - horizontalInset * 2 - desiredTotal) / items.size
            desiredWidths.map { it + extraPerItem }
        } else {
            List(items.size) { trackWidth / items.size }
        }
        val centers = buildList {
            var left = 0.dp
            slotWidths.forEach { width ->
                add(left + width / 2)
                left += width + gap
            }
        }
        fun lensGeometry(position: Float): Pair<Float, Float> {
            val leftIndex = floor(position).toInt().coerceIn(items.indices)
            val rightIndex = (leftIndex + 1).coerceAtMost(items.lastIndex)
            val fraction = (position - leftIndex).coerceIn(0f, 1f)
            val leftCenter = with(density) { centers[leftIndex].toPx() }
            val rightCenter = with(density) { centers[rightIndex].toPx() }
            val leftWidth = with(density) { slotWidths[leftIndex].toPx() }
            val rightWidth = with(density) { slotWidths[rightIndex].toPx() }
            val width = leftWidth + (rightWidth - leftWidth) * fraction
            val center = leftCenter + (rightCenter - leftCenter) * fraction
            return center - width / 2f to width
        }

        fun positionForX(x: Float): Float {
            val centersPx = centers.map { with(density) { it.toPx() } }
            if (x <= centersPx.first()) return 0f
            if (x >= centersPx.last()) return items.lastIndex.toFloat()
            val right = centersPx.indexOfFirst { it >= x }.coerceAtLeast(1)
            val left = right - 1
            val segment = (centersPx[right] - centersPx[left]).coerceAtLeast(1f)
            return left + ((x - centersPx[left]) / segment).coerceIn(0f, 1f)
        }

        fun nearestIndex(x: Float): Int = centers.indices.minByOrNull { index ->
            abs(x - with(density) { centers[index].toPx() })
        } ?: currentSelectedIndex

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(CapsuleNavigationBarHeight)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .testTag("capsule-navigation-container")
                .shadow(14.dp, shape, clip = false)
                .clip(shape)
                .border(1.dp, MonetThemeOverlay.outline.copy(alpha = 0.42f), shape)
                .pointerInput(items.size, slotWidths) {
                    while (true) {
                        var lastX = 0f
                        var dragged = false
                        var cancelledByVerticalDrag = false
                        var cancelled = false
                        var released = false

                        try {
                            // 单次作用域在本次抬手后返回，才能先同步动画位置再退出拖动状态。
                            awaitPointerEventScope {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                val start = down.position
                                lastX = start.x
                                val pointerId = down.id

                                scaleAnimation?.cancel()
                                scaleAnimation = scope.launch {
                                    scale.animateTo(
                                        1.02f,
                                        spring(dampingRatio = 0.25f, stiffness = 250f)
                                    )
                                }

                                while (!released) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == pointerId }
                                    if (change == null || event.changes.any {
                                            it.id != pointerId && it.pressed
                                        }
                                    ) {
                                        cancelled = true
                                        break
                                    }
                                    if (change.isConsumed) {
                                        cancelled = true
                                        break
                                    }
                                    if (!change.pressed) {
                                        lastX = change.position.x
                                        if (dragged) {
                                            val trackX = (lastX - with(density) {
                                                horizontalInset.toPx()
                                            }).coerceIn(0f, with(density) { trackWidth.toPx() })
                                            val finalPosition = positionForX(trackX)
                                            val finalPreview = finalPosition.roundToInt()
                                                .coerceIn(items.indices)
                                            if (finalPreview != previewIndex) {
                                                haptic.performHapticFeedback(
                                                    HapticFeedbackType.TextHandleMove
                                                )
                                                previewIndex = finalPreview
                                            }
                                            dragLensPosition = finalPosition
                                        }
                                        change.consume()
                                        released = true
                                        break
                                    }

                                    val dx = change.position.x - start.x
                                    val dy = change.position.y - start.y
                                    if (!dragged && !cancelledByVerticalDrag &&
                                        abs(dy) > viewConfiguration.touchSlop && abs(dy) > abs(dx)
                                    ) {
                                        cancelledByVerticalDrag = true
                                    }
                                    if (!dragged && !cancelledByVerticalDrag &&
                                        abs(dx) > viewConfiguration.touchSlop && abs(dx) > abs(dy)
                                    ) {
                                        dragged = true
                                        dragLensPosition = lensPosition.value
                                        isDragging = true
                                    }

                                    if (dragged) {
                                        val trackX = (change.position.x - with(density) {
                                            horizontalInset.toPx()
                                        }).coerceIn(0f, with(density) { trackWidth.toPx() })
                                        val nextPosition = positionForX(trackX)
                                        val nextPreview = nextPosition.roundToInt()
                                            .coerceIn(items.indices)
                                        if (nextPreview != previewIndex) {
                                            haptic.performHapticFeedback(
                                                HapticFeedbackType.TextHandleMove
                                            )
                                            previewIndex = nextPreview
                                        }
                                        dragLensPosition = nextPosition
                                    }
                                    lastX = change.position.x
                                    change.consume()
                                }
                            }

                            if (released && !cancelled && !cancelledByVerticalDrag) {
                                val trackX = (lastX - with(density) {
                                    horizontalInset.toPx()
                                }).coerceIn(0f, with(density) { trackWidth.toPx() })
                                val selected = nearestIndex(trackX)
                                if (dragged) {
                                    latestOnSelect(selected)
                                } else if (selected == currentSelectedIndex) {
                                    latestOnReselect(selected)
                                } else {
                                    latestOnSelect(selected)
                                }
                            }
                        } finally {
                            if (dragged) {
                                withContext(NonCancellable) {
                                    lensPosition.snapTo(dragLensPosition)
                                }
                            }
                            isDragging = false
                            previewIndex = currentSelectedIndex
                            scaleAnimation?.cancel()
                            scaleAnimation = scope.launch {
                                scale.animateTo(
                                    1f,
                                    spring(dampingRatio = 0.25f, stiffness = 250f)
                                )
                            }
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            val (lensLeft, lensWidth) = lensGeometry(
                if (isDragging) dragLensPosition else lensPosition.value
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .capsuleNavigationAppearance(
                        hazeState = hazeState,
                        shape = shape
                    )
                    .testTag("capsule-navigation-background")
            )
            Box(
                modifier = Modifier
                    .padding(start = horizontalInset, top = horizontalInset, bottom = horizontalInset)
                    .fillMaxHeight()
                    .offset {
                        IntOffset(
                            x = lensLeft.roundToInt(),
                            y = 0
                        )
                    }
                    .width(with(density) { lensWidth.toDp() })
                    .clip(RoundedCornerShape(28.dp))
                    .background(
                        if (hazeState == null) {
                            MonetThemeOverlay.selectedControl.copy(alpha = 1f)
                        } else {
                            MonetThemeOverlay.selectedControl.copy(alpha = 0.58f)
                        }
                    )
                    .testTag("capsule-navigation-lens")
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalInset, vertical = horizontalInset)
                    .semantics { selectableGroup() },
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                items.forEachIndexed { index, item ->
                    CapsuleNavigationItem(
                        item = item,
                        selected = index == if (isDragging) previewIndex else validSelectedIndex,
                        selectedSemantics = index == validSelectedIndex,
                        width = slotWidths[index],
                        onClick = {
                            if (index == currentSelectedIndex) latestOnReselect(index)
                            else latestOnSelect(index)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CapsuleNavigationItem(
    item: CapsuleNavItem,
    selected: Boolean,
    selectedSemantics: Boolean,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) MonetThemeOverlay.onSelectedControl
        else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "capsule-navigation-content"
    )
    val scale = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        scale.animateTo(
            if (selected) 1.04f else 1f,
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
        )
    }
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .clip(RoundedCornerShape(28.dp))
            .clearAndSetSemantics {
                role = Role.Tab
                this.selected = selectedSemantics
                contentDescription = item.label
                onClick(label = "Select ${item.label}") {
                    onClick()
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            modifier = Modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (item.iconPainterRes != null) {
                Icon(
                    painter = painterResource(item.iconPainterRes),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.height(22.dp)
                )
            } else {
                Icon(
                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.height(22.dp)
                )
            }
            Text(
                text = item.label,
                color = contentColor,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}
