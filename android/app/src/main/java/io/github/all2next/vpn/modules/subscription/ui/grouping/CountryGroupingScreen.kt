package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import io.github.all2next.vpn.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.model.NodeSource
import io.github.all2next.vpn.modules.node.api.CountryContinent
import io.github.all2next.vpn.modules.node.api.CountryOption
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction

@Composable
internal fun CountryGroupingDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onCountrySelected: (String) -> Unit,
    onViewCountryDetails: (CountryOption) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp = 16.dp
) {
    val countries by screenState.countryOptions.collectAsStateWithLifecycle()
    val selectedNodeGroupId by screenState.selectedNodeGroupId.collectAsStateWithLifecycle()
    val isLoading by screenState.isLoading.collectAsStateWithLifecycle()
    val subscriptionGroups by screenState.subscriptionGroups.collectAsStateWithLifecycle()
    val personalGroups by screenState.userSubscriptionGroups.collectAsStateWithLifecycle()
    val allSubscriptionNodes by screenState.allSubscriptionNodes.collectAsStateWithLifecycle()
    val selectedSourceIds by screenState.countryGroupingSourceIds.collectAsStateWithLifecycle()
    val subscriptionNodeCounts = remember(allSubscriptionNodes) {
        allSubscriptionNodes
            .asSequence()
            .filter { it.source == NodeSource.SUBSCRIPTION }
            .mapNotNull { node -> node.subscriptionSourceId }
            .groupingBy { it }
            .eachCount()
    }
    val sourceOptions = buildList {
        subscriptionGroups.forEach { group ->
            add(
                CountryGroupingSourceOption(
                    id = NodeGroupKey.Subscription(group.sourceId).value,
                    name = group.name,
                    kind = "官方源",
                    nodeCount = subscriptionNodeCounts[group.sourceId] ?: 0
                )
            )
        }
        personalGroups.forEach { group ->
            add(
                CountryGroupingSourceOption(
                    id = group.id,
                    name = group.name,
                    kind = "私人源",
                    nodeCount = group.nodeCount
                )
            )
        }
    }

    CountryGroupingScreen(
        countries = countries,
        selectedNodeGroupId = selectedNodeGroupId,
        isLoading = isLoading,
        sourceOptions = sourceOptions,
        selectedSourceIds = selectedSourceIds,
        onCountrySelected = onCountrySelected,
        onViewCountryDetails = onViewCountryDetails,
        onSaveSourceIds = screenState::setCountryGroupingSourceIds,
        onBack = onBack,
        bottomContentPadding = bottomContentPadding,
        reselectEvents = reselectEvents
    )
}

@Composable
private fun CountryGroupingScreen(
    countries: List<CountryOption>,
    selectedNodeGroupId: String?,
    isLoading: Boolean,
    sourceOptions: List<CountryGroupingSourceOption>,
    selectedSourceIds: Set<String>?,
    onCountrySelected: (String) -> Unit,
    onViewCountryDetails: (CountryOption) -> Unit,
    onSaveSourceIds: (Set<String>) -> Unit,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    reselectEvents: Flow<Unit>
) {
    var sourceDialogVisible by rememberSaveable { mutableStateOf(false) }
    var collapsedContinentMask by rememberSaveable { mutableIntStateOf((1 shl CountryContinent.entries.size) - 1) }
    var draftSourceIds by remember { mutableStateOf(emptySet<String>()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedSearchQuery = searchQuery.trim()
    val availableSourceIds = remember(sourceOptions) {
        sourceOptions.mapTo(mutableSetOf()) { it.id }
    }
    val isAllSourcesSelected = selectedSourceIds == null ||
        selectedSourceIds.containsAll(availableSourceIds)
    val visibleCountries = remember(countries, normalizedSearchQuery) {
        if (normalizedSearchQuery.isEmpty()) {
            countries
        } else {
            countries.filter { country ->
                country.name.contains(normalizedSearchQuery, ignoreCase = true) ||
                    country.code.contains(normalizedSearchQuery, ignoreCase = true) ||
                    country.continent.title.contains(normalizedSearchQuery, ignoreCase = true)
            }
        }
    }
    val countriesByContinent = remember(visibleCountries) {
        visibleCountries.groupBy(CountryOption::continent)
    }
    val listState = rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(reselectEvents) {
        reselectEvents.collect { listState.animateScrollToItem(0) }
    }

    GroupListLayout(
        title = "地区组",
        query = searchQuery,
        placeholder = "搜索地区名称或代码",
        onQueryChange = { searchQuery = it },
        onBack = onBack,
        filterLabel = "选择参与地区组的仓库源",
        filtered = !isAllSourcesSelected,
        onFilter = {
            draftSourceIds = selectedSourceIds
                ?.intersect(availableSourceIds)
                ?: availableSourceIds
            sourceDialogVisible = true
        }
    ) {
        when {
            visibleCountries.isNotEmpty() -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 14.dp, bottom = bottomContentPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CountryContinent.entries.forEach { continent ->
                    val section = countriesByContinent[continent] ?: return@forEach
                    val bit = 1 shl continent.ordinal
                    item(key = "continent:${continent.name}") {
                        ContinentCard(
                            continent = continent,
                            countries = section,
                            selectedNodeGroupId = selectedNodeGroupId,
                            expanded = normalizedSearchQuery.isNotEmpty() || (collapsedContinentMask and bit) == 0,
                            searching = normalizedSearchQuery.isNotEmpty(),
                            onToggle = { collapsedContinentMask = collapsedContinentMask xor bit },
                            onCountrySelected = onCountrySelected,
                            onViewCountryDetails = onViewCountryDetails
                        )
                    }
                }
            }

            isLoading -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
            }

            else -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomContentPadding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = when {
                        normalizedSearchQuery.isNotEmpty() -> "没有匹配的地区组"
                        sourceOptions.isNotEmpty() && selectedSourceIds?.isEmpty() == true ->
                            "尚未选择仓库源，请点击右上角选择"
                        else -> "暂无可选择的地区组"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (sourceDialogVisible) {
        AppAlertDialog(
            contentScrolls = true,
            onDismissRequest = { sourceDialogVisible = false },
            title = { Text("选择仓库源") },
            text = {
                Column {
                    Text(
                        text = "所选仓库源中的节点会按地区重新汇总。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { draftSourceIds = availableSourceIds }) {
                            Text("全选")
                        }
                        TextButton(onClick = { draftSourceIds = emptySet() }) {
                            Text("清空")
                        }
                    }
                    if (sourceOptions.isEmpty()) {
                        Text(
                            text = "暂无仓库源",
                            modifier = Modifier.padding(vertical = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(sourceOptions, key = CountryGroupingSourceOption::id) { option ->
                                val checked = option.id in draftSourceIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .toggleable(value = checked, role = Role.Checkbox) {
                                            draftSourceIds = if (checked) {
                                                draftSourceIds - option.id
                                            } else {
                                                draftSourceIds + option.id
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = option.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${option.kind} · ${option.nodeCount} 个节点",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Checkbox(checked = checked, onCheckedChange = null)
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                DialogAction(onClick = { sourceDialogVisible = false }) {
                    Text("取消")
                }
            },
            confirmButton = {
                DialogAction(
                    onClick = {
                        onSaveSourceIds(draftSourceIds)
                        sourceDialogVisible = false
                    }
                ) {
                    Text("应用")
                }
            }
        )
    }
}

@Composable
private fun ContinentCard(
    continent: CountryContinent,
    countries: List<CountryOption>,
    selectedNodeGroupId: String?,
    expanded: Boolean,
    searching: Boolean,
    onToggle: () -> Unit,
    onCountrySelected: (String) -> Unit,
    onViewCountryDetails: (CountryOption) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val (map, tint) = when (continent) {
        CountryContinent.ASIA -> R.drawable.continent_asia to Color(0xFF1681F5)
        CountryContinent.NORTH_AMERICA -> R.drawable.continent_north_america to Color(0xFF20AA72)
        CountryContinent.EUROPE -> R.drawable.continent_europe to Color(0xFF8957E5)
        CountryContinent.AFRICA -> R.drawable.continent_africa to Color(0xFFE6A119)
        CountryContinent.SOUTH_AMERICA -> R.drawable.continent_south_america to Color(0xFFF47735)
        CountryContinent.OCEANIA -> R.drawable.continent_oceania to Color(0xFF10ABC5)
        CountryContinent.ANTARCTICA -> R.drawable.continent_antarctica to Color(0xFF72A2CF)
        CountryContinent.UNKNOWN -> null to colors.onSurfaceVariant
    }
    val selected = countries.firstOrNull { selectedNodeGroupId == NodeGroupKey.Country(it.code).value }
    val angle by animateFloatAsState(if (expanded) 90f else 0f, label = "大洲展开箭头")
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface
    ) {
        Column {
            val toggle = if (searching) Modifier else Modifier
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开", onClick = onToggle)
            Row(
                Modifier.fillMaxWidth().then(toggle).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier.size(44.dp).background(tint.copy(alpha = if (dark) 0.22f else 0.12f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (map == null) Text("🌐", fontSize = 24.sp)
                    else Icon(painterResource(map), null, Modifier.size(34.dp), tint = tint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(continent.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${countries.size} 个地区 · ${countries.sumOf { it.nodeCount }} 个节点",
                        fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant
                    )
                }
                if (selected != null) {
                    Icon(Icons.Rounded.Check, "已选择${selected.name}", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
                if (!searching) {
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp).rotate(angle), tint = colors.outline)
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(expandFrom = Alignment.Top),
                exit = shrinkVertically(shrinkTowards = Alignment.Top)
            ) {
                Column {
                    countries.forEach { country ->
                        HorizontalDivider(Modifier.padding(start = 68.dp), thickness = 0.5.dp,
                            color = colors.onSurface.copy(alpha = 0.14f))
                        CountryCard(
                            country = country,
                            selected = country == selected,
                            onClick = { onCountrySelected(country.code) },
                            onViewDetails = { onViewCountryDetails(country) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryCard(
    country: CountryOption,
    selected: Boolean,
    onClick: () -> Unit,
    onViewDetails: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Text(country.marker, fontSize = if (country.code == "TW") 16.sp else 27.sp,
                fontWeight = FontWeight.SemiBold)
        }
        Text(country.name, Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("${country.nodeCount} 个节点", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selected) {
            Icon(Icons.Rounded.Check, "已选中", Modifier.padding(start = 6.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        IconButton(onClick = onViewDetails) {
            Icon(Icons.Outlined.Info, "查看${country.name}的线路详情", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}
