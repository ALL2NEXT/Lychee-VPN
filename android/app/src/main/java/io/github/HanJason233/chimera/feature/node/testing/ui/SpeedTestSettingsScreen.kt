package io.github.HanJason233.chimera.feature.node.testing.ui

import kotlinx.coroutines.flow.StateFlow
import io.github.HanJason233.chimera.feature.node.testing.ui.IpAddressTestSettingsEditorContent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.HanJason233.chimera.shared.model.IpAddressTestSettings
import io.github.HanJason233.chimera.shared.model.SpeedTestSettings
import io.github.HanJason233.chimera.shared.model.SpeedTestStage
import io.github.HanJason233.chimera.shared.model.isStageEnabled
import io.github.HanJason233.chimera.shared.model.normalizeSpeedTestStageOrder
import io.github.HanJason233.chimera.shared.ui.AppScreenScaffold
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpeedTestSettingsScreen(
    homeSettingsFlow: StateFlow<SpeedTestSettings>,
    manualSettingsFlow: StateFlow<SpeedTestSettings>,
    ipAddressSettingsFlow: StateFlow<IpAddressTestSettings>,
    onHomeSettingsChanged: (SpeedTestSettings) -> Unit,
    onManualSettingsChanged: (SpeedTestSettings) -> Unit,
    onIpAddressSettingsChanged: (IpAddressTestSettings) -> Unit,
    onBack: () -> Unit
) {
    val homeSettings by homeSettingsFlow.collectAsStateWithLifecycle()
    val manualSettings by manualSettingsFlow.collectAsStateWithLifecycle()
    val ipAddressTestSettings by ipAddressSettingsFlow.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(pageCount = { 2 })
    val coroutineScope = rememberCoroutineScope()

    AppScreenScaffold(
        title = "测试",
        onBack = onBack,
        contentPadding = PaddingValues(0.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = pagerState.currentPage) {
                Tab(
                    selected = pagerState.currentPage == 0,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(0) } },
                    text = { Text("优选测试", maxLines = 1) }
                )
                Tab(
                    selected = pagerState.currentPage == 1,
                    onClick = { coroutineScope.launch { pagerState.animateScrollToPage(1) } },
                    text = { Text("手动测试", maxLines = 1) }
                )
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) { page ->
                val isHomeTab = page == 0
                SpeedTestSettingsPage(
                    settings = if (isHomeTab) homeSettings else manualSettings,
                    isHomeTab = isHomeTab,
                    ipAddressTestSettings = ipAddressTestSettings,
                    onIpAddressTestSettingsChange = onIpAddressSettingsChanged,
                    onSave = { settings ->
                        if (isHomeTab) {
                            onHomeSettingsChanged(settings)
                        } else {
                            onManualSettingsChanged(settings)
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpeedTestSettingsPage(
    settings: SpeedTestSettings,
    isHomeTab: Boolean,
    ipAddressTestSettings: IpAddressTestSettings,
    onIpAddressTestSettingsChange: (IpAddressTestSettings) -> Unit,
    onSave: (SpeedTestSettings) -> Unit
) {
    var editingStage by remember { mutableStateOf<SpeedTestStage?>(null) }
    var editingIpAddressSettings by remember { mutableStateOf(false) }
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
                    targetStage != null && targetStage != activeStage &&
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
                        (targetInfo.offset + targetInfo.size - draggedItemHeight).toFloat()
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

    fun setStageEnabled(stage: SpeedTestStage, enabled: Boolean) {
        val updatedSettings = when (stage) {
            SpeedTestStage.TCPING -> currentSettings.copy(tcpingEnabled = enabled)
            SpeedTestStage.URL_TEST -> currentSettings.copy(urlTestEnabled = enabled)
            SpeedTestStage.BANDWIDTH -> currentSettings.copy(bandwidthEnabled = enabled)
            SpeedTestStage.LINK_TYPE -> currentSettings.copy(linkTypeTestEnabled = enabled)
            SpeedTestStage.IP_QUALITY -> currentSettings.copy(unlockTestsEnabled = enabled)
        }
        currentSettings = updatedSettings
        latestOnSave(updatedSettings)
    }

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

    BackHandler(enabled = editingStage != null || editingIpAddressSettings) {
        if (editingIpAddressSettings) editingIpAddressSettings = false else editingStage = null
    }

    val selectedStage = editingStage
    Column(modifier = Modifier.fillMaxSize()) {
        if (selectedStage == null && !editingIpAddressSettings) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                itemsIndexed(
                    items = displayedStages,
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
                        SpeedTestStageSummaryCard(
                            stage = stage,
                            settings = currentSettings,
                            isHomeTab = isHomeTab,
                            enabled = currentSettings.isStageEnabled(stage),
                            hasSwitch = isHomeTab,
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
                            onClick = { editingStage = stage },
                            onToggle = { enabled -> setStageEnabled(stage, enabled) }
                        )
                        Divider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
                if (!isHomeTab) {
                    item(key = "ip-address-test-settings") {
                        IpAddressTestSettingsSummaryCard(
                            settings = ipAddressTestSettings,
                            onClick = { editingIpAddressSettings = true }
                        )
                        Divider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            }
        } else if (editingIpAddressSettings) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)
            ) {
                TextButton(onClick = { editingIpAddressSettings = false }) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                    Text("返回测试项")
                }
                IpAddressTestSettingsEditorContent(
                    settings = ipAddressTestSettings,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onSettingsChange = onIpAddressTestSettingsChange
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)
            ) {
                TextButton(onClick = { editingStage = null }) {
                    Icon(Icons.Outlined.ArrowBack, contentDescription = null)
                    Text("返回测试项")
                }
                SpeedTestSettingsEditorContent(
                    settings = currentSettings,
                    stage = requireNotNull(selectedStage),
                    isHomeTab = isHomeTab,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onSettingsChange = { updatedSettings ->
                        val settingsWithOrder = updatedSettings.copy(stageOrder = displayedStages)
                        currentSettings = settingsWithOrder
                        onSave(settingsWithOrder)
                    }
                )
            }
        }
    }
}

@Composable
private fun IpAddressTestSettingsSummaryCard(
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
        add(enabledFamilies)
        add("$enabledProbeCount 个探针")
        add("${settings.timeoutSeconds} 秒超时")
    }.filter(String::isNotBlank).joinToString(" · ")

    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("6. IP 出口检测", style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(summary, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            IconButton(onClick = onClick) {
                Icon(Icons.Outlined.Edit, contentDescription = "编辑 IP 出口检测设置")
            }
        }
    }
}

@Composable
private fun SpeedTestStageSummaryCard(
    stage: SpeedTestStage,
    settings: SpeedTestSettings,
    isHomeTab: Boolean,
    enabled: Boolean,
    hasSwitch: Boolean,
    modifier: Modifier = Modifier,
    elevation: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val summary = when (stage) {
        SpeedTestStage.TCPING -> "连接可达性 · ${settings.tcpingTimeoutMs} ms 超时"
        SpeedTestStage.URL_TEST -> "204 URL 连通性 · ${settings.urlTestUrl}"
        SpeedTestStage.BANDWIDTH -> "下载测速 · ${settings.bandwidthTestDurationMs / 1_000f} 秒"
        SpeedTestStage.LINK_TYPE -> if (isHomeTab) {
            val acceptedTypes = buildList {
                if (settings.linkTypeAcceptDirect) add("直连")
                if (settings.linkTypeAcceptRelay) add("普通中转")
                if (settings.linkTypeAcceptCdnRelay) add("CDN 中转")
            }
            "保留：${acceptedTypes.joinToString().ifBlank { "未选择类型" }}"
        } else {
            "检测并记录线路类型"
        }
        SpeedTestStage.IP_QUALITY -> if (isHomeTab) {
            "所选 ${settings.unlockTestIds.size} 项全部支持时保留线路"
        } else {
            "检测所选 ${settings.unlockTestIds.size} 项并记录结果"
        }
    }
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = elevation
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${stage.number}. ${stage.title}",
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )

            }
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                IconButton(onClick = onClick) {
                    Icon(Icons.Outlined.Edit, contentDescription = "编辑${stage.title}")
                }
                if (hasSwitch) {
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier.scale(0.7f),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onSecondary,
                            checkedTrackColor = MaterialTheme.colorScheme.secondary
                        )
                    )
                }
            }
        }
    }
}
