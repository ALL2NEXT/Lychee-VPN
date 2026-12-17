package io.github.all2next.vpn.modules.node.testing.ui

import kotlinx.coroutines.flow.StateFlow
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.key
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import io.github.all2next.vpn.shared.model.SpeedTestCategory
import io.github.all2next.vpn.shared.model.SpeedTestStage
import io.github.all2next.vpn.shared.model.normalizeSpeedTestStageOrder
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun SpeedTestSettingsScreen(
    settingsFlow: StateFlow<SpeedTestSettings>,
    ipAddressSettingsFlow: StateFlow<IpAddressTestSettings>,
    onSettingsChanged: (SpeedTestSettings) -> Unit,
    onIpAddressSettingsChanged: (IpAddressTestSettings) -> Unit,
    onBack: () -> Unit
) {
    val settings by settingsFlow.collectAsStateWithLifecycle()
    val ipSettings by ipAddressSettingsFlow.collectAsStateWithLifecycle()
    SpeedTestSettingsPage(settings, ipSettings, onIpAddressSettingsChanged, onSettingsChanged, onBack)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpeedTestSettingsPage(
    settings: SpeedTestSettings,
    ipAddressTestSettings: IpAddressTestSettings,
    onIpAddressTestSettingsChange: (IpAddressTestSettings) -> Unit,
    onSave: (SpeedTestSettings) -> Unit,
    onBack: () -> Unit
) {
    var editingRules by rememberSaveable { mutableStateOf(false) }
    var editingStage by rememberSaveable { mutableStateOf<SpeedTestStage?>(null) }
    var addressEditor by rememberSaveable { mutableStateOf<AddressTest?>(null) }
    var currentSettings by remember(settings) { mutableStateOf(settings) }
    var displayedStages by remember {
        mutableStateOf(normalizeSpeedTestStageOrder(settings.stageOrder))
    }
    var draggedStage by remember { mutableStateOf<SpeedTestStage?>(null) }
    var predictedDraggedItemTop by remember { mutableFloatStateOf(0f) }
    var settlingStage by remember { mutableStateOf<SpeedTestStage?>(null) }
    var pendingSettleOffset by remember { mutableFloatStateOf(0f) }
    var draggedItemTop by remember { mutableFloatStateOf(0f) }
    var draggedItemHeight by remember { mutableFloatStateOf(1f) }
    var dragDistance by remember { mutableFloatStateOf(0f) }
    var autoScrollAmount by remember { mutableFloatStateOf(0f) }
    var isMoveLayoutPending by remember { mutableStateOf(false) }
    var isDropPending by remember { mutableStateOf(false) }
    var pendingLayoutIndex by remember { mutableIntStateOf(-1) }
    val settleOffsetAnimation = remember { Animatable(0f) }

    val listState = rememberLazyListState()
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val autoScrollThreshold = with(density) { 56.dp.toPx() }
    val maxAutoScrollPerFrame = with(density) { 12.dp.toPx() }
    val latestSettings by rememberUpdatedState(currentSettings)
    val latestOnSave by rememberUpdatedState(onSave)

    LaunchedEffect(settings.stageOrder) {
        val latestStages = normalizeSpeedTestStageOrder(settings.stageOrder)
        if (draggedStage == null) {
            displayedStages = latestStages
        } else {
            val latestByStage = latestStages.associateBy { it }
            val displayed = displayedStages.mapNotNull(latestByStage::get)
            displayedStages = displayed + latestStages.filterNot(displayed::contains)
        }
    }
    val updateAutoScrollAmount = rememberUpdatedState<() -> Unit>(
        newValue = {
            val layoutInfo = listState.layoutInfo
            val dragTop = draggedItemTop + dragDistance
            val dragBottom = dragTop + draggedItemHeight
            val distanceFromTop = dragTop - layoutInfo.viewportStartOffset
            val distanceFromBottom = layoutInfo.viewportEndOffset - dragBottom
            autoScrollAmount = when {
                distanceFromTop < autoScrollThreshold ->
                    -maxAutoScrollPerFrame *
                        ((autoScrollThreshold - distanceFromTop) / autoScrollThreshold).coerceIn(0f, 1f)
                distanceFromBottom < autoScrollThreshold ->
                    maxAutoScrollPerFrame *
                        ((autoScrollThreshold - distanceFromBottom) / autoScrollThreshold).coerceIn(0f, 1f)
                else -> 0f
            }
        }
    )

    val moveDraggedStage = rememberUpdatedState<(SpeedTestStage) -> Unit>(
        newValue = { activeStage ->
            if (!isMoveLayoutPending) {
                val visibleItems = listState.layoutInfo.visibleItemsInfo
                val dragTop = draggedItemTop + dragDistance
                val dragBottom = dragTop + draggedItemHeight
                val targetInfo = visibleItems.firstOrNull { item ->
                    val targetName = (item.key as? String)
                        ?.takeIf { it.startsWith("stage:") }
                        ?.removePrefix("stage:")
                    val targetCenter = item.offset + item.size / 2f
                    val targetStage = targetName?.let { name ->
                        SpeedTestStage.entries.firstOrNull { it.name == name }
                    }
                    targetStage != null && targetStage.category == activeStage.category &&
                        targetStage != activeStage &&
                        targetCenter >= dragTop && targetCenter <= dragBottom
                }
                val targetName = (targetInfo?.key as? String)
                    ?.takeIf { it.startsWith("stage:") }
                    ?.removePrefix("stage:")
                val targetStage = targetName?.let { name ->
                    SpeedTestStage.entries.firstOrNull { it.name == name }
                }
                val sourceIndex = displayedStages.indexOf(activeStage)
                val targetIndex = displayedStages.indexOf(targetStage)

                if (targetStage != null &&
                    sourceIndex >= 0 && targetIndex >= 0 &&
                    sourceIndex != targetIndex
                ) {
                    // 等待 LazyColumn 完成换位布局，再响应下一次拖动位置变化。
                    predictedDraggedItemTop = if (targetIndex > sourceIndex) {
                        targetInfo.offset + targetInfo.size - draggedItemHeight
                    } else {
                        targetInfo.offset.toFloat()
                    }
                    pendingLayoutIndex = targetInfo.index
                    isMoveLayoutPending = true
                    displayedStages = displayedStages.toMutableList().apply {
                        add(targetIndex, removeAt(sourceIndex))
                    }
                }
            }
        }
    )

    LaunchedEffect(isMoveLayoutPending, pendingLayoutIndex, draggedStage) {
        val activeStage = draggedStage
        val expectedIndex = pendingLayoutIndex
        if (!isMoveLayoutPending || activeStage == null || expectedIndex < 0) {
            return@LaunchedEffect
        }
        withTimeoutOrNull(1_000L) {
            snapshotFlow {
                listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.key == "stage:${activeStage.name}" }
                    ?.index
            }.first { it == expectedIndex }
        }
        if (draggedStage == activeStage && pendingLayoutIndex == expectedIndex) {
            isMoveLayoutPending = false
        }
    }

    val finishStageDrag = rememberUpdatedState<() -> Unit>(
        newValue = {
            val activeStage = draggedStage
            val activeItemOffset = activeStage?.let { stage ->
                val activeItemInfo = listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.key == "stage:${stage.name}" }
                if (
                    isMoveLayoutPending ||
                    (pendingLayoutIndex >= 0 && activeItemInfo?.index != pendingLayoutIndex)
                ) {
                    predictedDraggedItemTop
                } else {
                    activeItemInfo?.offset?.toFloat()
                }
            }
            if (activeStage != null && activeItemOffset != null) {
                val currentTranslation = draggedItemTop + dragDistance - activeItemOffset
                if (kotlin.math.abs(currentTranslation) > 0.5f) {
                    pendingSettleOffset = currentTranslation
                    settlingStage = activeStage
                }
            }

            val normalizedSavedOrder = normalizeSpeedTestStageOrder(latestSettings.stageOrder)
            if (displayedStages != normalizedSavedOrder) {
                // 松手时一次性保存卡片顺序。
                val updatedSettings = latestSettings.copy(stageOrder = displayedStages)
                currentSettings = updatedSettings
                latestOnSave(updatedSettings)
            }
            draggedStage = null
            isMoveLayoutPending = false
            pendingLayoutIndex = -1
            isDropPending = false
            autoScrollAmount = 0f
        }
    )

    val requestFinishStageDrag = rememberUpdatedState<() -> Unit>(
        newValue = {
            if (isMoveLayoutPending) {
                isDropPending = true
            } else {
                finishStageDrag.value()
            }
        }
    )

    LaunchedEffect(isDropPending, isMoveLayoutPending, draggedStage) {
        if (isDropPending && !isMoveLayoutPending && draggedStage != null) {
            finishStageDrag.value()
        }
    }

    LaunchedEffect(draggedStage) {
        if (draggedStage == null) return@LaunchedEffect
        while (true) {
            val scrollDelta = autoScrollAmount
            if (scrollDelta != 0f) {
                listState.scroll { scrollBy(scrollDelta) }
                draggedStage?.let(moveDraggedStage.value)
            }
            withFrameNanos { }
        }
    }

    LaunchedEffect(settlingStage) {
        val stage = settlingStage ?: return@LaunchedEffect
        settleOffsetAnimation.snapTo(pendingSettleOffset)
        settleOffsetAnimation.animateTo(
            targetValue = 0f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
        )
        if (settlingStage == stage) settlingStage = null
    }

    val stageEditor = editingStage
    val address = addressEditor
    val detailTitle = if (editingRules) "自动优选规则" else stageEditor?.title ?: address?.title
    // 每个子页单独持有导航栏的返回状态，列表滚动和排序状态留在外层。
    key(detailTitle) {
        AppScreenScaffold(
            title = detailTitle ?: "节点测试",
            contentPadding = PaddingValues(0.dp),
            onBack = {
                when {
                    editingRules -> editingRules = false
                    stageEditor != null -> editingStage = null
                    address != null -> addressEditor = null
                    else -> onBack()
                }
            }
        ) {
            if (editingRules) {
                AutoSelectionRules(settings, onSave)
            } else if (address != null) {
                IpAddressTestSettingsEditorContent(
                    entry = address == AddressTest.ENTRY,
                    settings = ipAddressTestSettings,
                    modifier = Modifier.fillMaxSize(),
                    onSettingsChange = onIpAddressTestSettingsChange
                )
            } else if (stageEditor != null) {
                SpeedTestSettingsEditorContent(
                    settings = currentSettings,
                    stage = stageEditor,
                    modifier = Modifier.fillMaxSize(),
                    onSettingsChange = { updated ->
                        currentSettings = updated.copy(stageOrder = displayedStages)
                        onSave(currentSettings)
                    }
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    item(key = "auto-selection-rules") {
                        SettingsListSectionHeader("自动优选")
                        SettingsListRow(
                            icon = Icons.Outlined.Tune,
                            title = "自动优选规则",
                            subtitle = "参与优选的测试项、保留数量和解锁条件",
                            onClick = { editingRules = true }
                        )
                    }
                    SpeedTestCategory.entries.forEach { category ->
                        item(key = "category:${category.name}") {
                            SettingsListSectionHeader(category.title)
                        }
                        itemsIndexed(
                            items = displayedStages.filter { it.category == category },
                            key = { _, stage -> "stage:${stage.name}" }
                        ) { _, stage ->
                            val isDragging = draggedStage == stage
                            val isSettling = settlingStage == stage
                            val elevation by animateDpAsState(
                                targetValue = if (isDragging) 4.dp else 0.dp,
                                label = "SpeedTestStageDragElevation"
                            )
                            val placementModifier = if (isDragging || isSettling) {
                                val itemOffset = if (isDragging && isMoveLayoutPending) {
                                    predictedDraggedItemTop
                                } else {
                                    listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == "stage:${stage.name}" }
                                        ?.offset
                                        ?.toFloat() ?: draggedItemTop
                                }
                                Modifier.graphicsLayer {
                                    translationY = if (isDragging) {
                                        draggedItemTop + dragDistance - itemOffset
                                    } else {
                                        settleOffsetAnimation.value
                                    }
                                }
                            } else {
                                Modifier.animateItem()
                            }

                            Column(
                                modifier = Modifier
                                    .zIndex(if (isDragging || isSettling) 1f else 0f)
                                    .then(placementModifier)
                            ) {
                                SpeedTestStageSummaryRow(
                                    stage = stage,
                                    settings = currentSettings,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerInput(stage) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    hapticFeedback.performHapticFeedback(
                                                        HapticFeedbackType.LongPress
                                                    )
                                                    settlingStage = null
                                                    val info = listState.layoutInfo.visibleItemsInfo
                                                        .firstOrNull { it.key == "stage:${stage.name}" }
                                                    isMoveLayoutPending = false
                                                    isDropPending = false
                                                    pendingLayoutIndex = -1
                                                    draggedStage = stage
                                                    draggedItemTop = info?.offset?.toFloat() ?: 0f
                                                    draggedItemHeight = info?.size?.toFloat() ?: 1f
                                                    predictedDraggedItemTop = draggedItemTop
                                                    dragDistance = 0f
                                                    updateAutoScrollAmount.value()
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    dragDistance += amount.y
                                                    updateAutoScrollAmount.value()
                                                    draggedStage?.let(moveDraggedStage.value)
                                                },
                                                onDragEnd = { requestFinishStageDrag.value() },
                                                onDragCancel = { requestFinishStageDrag.value() }
                                            )
                                        },
                                    elevation = elevation,
                                    onClick = { editingStage = stage }
                                )
                            }
                        }
                    }
                    item(key = "address-heading") { SettingsListSectionHeader("IP 地址检测") }
                    items(AddressTest.entries, key = { it.name }) { test ->
                        IpAddressTestSettingsSummaryRow(
                            settings = ipAddressTestSettings,
                            test = test,
                            onClick = { addressEditor = test }
                        )
                    }
                }
            }
        }
    }
}

private enum class AddressTest(val title: String) {
    ENTRY("入口检测"), EXIT("出口检测")
}

@Composable
private fun IpAddressTestSettingsSummaryRow(
    test: AddressTest,
    settings: IpAddressTestSettings,
    onClick: () -> Unit
) {
    val enabledFamilies = buildList {
        if (settings.ipv4Enabled) add("IPv4")
        if (settings.ipv6Enabled) add("IPv6")
    }.joinToString("/")
    val enabledProbeCount = settings.enabledProbeSources.size *
        (if (settings.ipv4Enabled) 1 else 0) +
        settings.enabledProbeSources.size * (if (settings.ipv6Enabled) 1 else 0)
    val summary = buildList {
        add(if (test == AddressTest.ENTRY) "服务器 IP · 地区 · CDN" else "IP · 地区 · CDN")
        add(enabledFamilies)
        if (test == AddressTest.EXIT) add("$enabledProbeCount 个探针")
        add("${settings.timeoutSeconds} 秒超时")
    }.filter(String::isNotBlank).joinToString(" · ")

    SettingsListRow(
        icon = if (test == AddressTest.ENTRY) Icons.AutoMirrored.Outlined.Login else Icons.AutoMirrored.Outlined.Logout,
        title = test.title,
        subtitle = summary,
        onClick = onClick
    )
}

@Composable
private fun SpeedTestStageSummaryRow(
    stage: SpeedTestStage,
    settings: SpeedTestSettings,
    modifier: Modifier = Modifier,
    elevation: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    val summary = when (stage) {
        SpeedTestStage.TCPING -> "连接可达性 · ${settings.tcpingTimeoutMs} ms 超时"
        SpeedTestStage.URL_TEST -> "204 URL 连通性 · ${settings.urlTestUrl}"
        SpeedTestStage.PACKET_LOSS -> "入口 ICMP · ${settings.packetLossCount} 次 · 间隔 ${settings.packetLossIntervalMs} ms"
        SpeedTestStage.BANDWIDTH -> "下载测速 · ${settings.bandwidthTestDurationMs / 1_000f} 秒"
        SpeedTestStage.IP_QUALITY -> "已选择 ${settings.unlockTestIds.size} 项服务"
    }
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.background,
        shadowElevation = elevation
    ) {
        SettingsListRow(
            icon = stage.settingsIcon(),
            title = stage.title,
            subtitle = summary,
            subtitleMaxLines = 1,
            onClick = onClick
        )
    }
}
