package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.CountryContinent
import io.github.all2next.vpn.modules.node.api.ui.nodeListProtocolLabel
import io.github.all2next.vpn.shared.model.*
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.DialogAction
import kotlinx.coroutines.flow.Flow

@Composable
internal fun PolicyGroupingDestination(
    screenState: NodeGroupingScreenState,
    reselectEvents: Flow<Unit>,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    requestedCountry: String?
) {
    val available by screenState.policyPool.collectAsStateWithLifecycle()
    val runtime by screenState.runtime.collectAsStateWithLifecycle()
    val prefs by screenState.policySettings.collectAsStateWithLifecycle()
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

    var sourceDialogVisible by rememberSaveable { mutableStateOf(false) }
    var draftSourceIds by remember { mutableStateOf(emptySet<String>()) }
    val availableSourceIds = sourceOptions.mapTo(mutableSetOf()) { it.id }
    var page by rememberSaveable { mutableStateOf(GLOBAL_SELECTOR) }
    var query by rememberSaveable(page) { mutableStateOf("") }
    val current = runtime
    val pool = current?.pool ?: available
    val group = pool.groups[page] ?: pool.groups[GLOBAL_SELECTOR]
    val root = group?.tag == GLOBAL_SELECTOR || group == null
    val choices = current?.selectors ?: prefs.saved
    val listState = rememberLazyListState()
    LaunchedEffect(requestedCountry) {
        if (requestedCountry != null) page = "policy-country-$requestedCountry"
    }
    LaunchedEffect(page) { listState.scrollToItem(0) }
    LaunchedEffect(reselectEvents) {
        reselectEvents.collect { page = GLOBAL_SELECTOR; listState.animateScrollToItem(0) }
    }
    val filter = query.trim()
    val members = remember(pool, group, filter) {
        fun matches(tag: String): Boolean {
            val node = pool.nodes[tag]
            val item = pool.groups[tag]
            return filter.isEmpty() || tag.substringAfterLast('-').contains(filter, true) ||
                item?.title?.contains(filter, true) == true || node?.name?.contains(filter, true) == true ||
                node?.getConnectionGroupName()?.contains(filter, true) == true ||
                item?.members?.any { pool.groups[it]?.title?.contains(filter, true) == true ||
                    pool.nodes[it]?.name?.contains(filter, true) == true } == true
        }
        group?.members.orEmpty().filter(::matches)
    }
    key(page) {
        GroupListLayout(
            title = if (root) "策略组" else group.title,
            query = query,
            placeholder = if (root) "搜索策略组或地区代码" else "搜索地区、节点或来源",
            onQueryChange = { query = it },
            showBack = !root,
            onBack = {
                if (root) onBack() else page = pool.groups.values.firstOrNull {
                    !it.automatic && page in it.members
                }?.tag ?: GLOBAL_SELECTOR
            },
            filterLabel = "选择参与策略组的仓库源",
            filtered = selectedSourceIds != null,
            onFilter = {
                draftSourceIds = selectedSourceIds?.intersect(availableSourceIds) ?: availableSourceIds
                sourceDialogVisible = true
            }
        ) {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp, bottom = bottomContentPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (root || current?.pending == true) item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
                        Text(when {
                            current == null -> "GLOBAL · 选择策略后连接"
                            !current.reachable -> "暂时无法读取内核状态"
                            else -> "GLOBAL · 默认出口  ${current.exit()?.getDisplayName() ?: "等待内核选择"}"
                        }, style = MaterialTheme.typography.titleSmall)
                        if (current != null && current.activeExits.isNotEmpty()) {
                            val names = current.activeExits.mapNotNull { pool.nodes[it]?.getDisplayName() }
                            Text("活跃出口  ${names.joinToString("、")}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (current?.pending == true) {
                            Text("正在使用已加载的配置。新配置有 ${available.nodes.size} 个有效节点。",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = screenState.applyChanges, enabled = available.nodes.isNotEmpty()) {
                                Text(if (available.nodes.isEmpty()) "无可用节点，暂不能应用" else "重建连接并应用")
                            }
                        }
                    }
                }
                if (members.isEmpty()) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        if (isLoading) CircularProgressIndicator() else Text(when {
                            filter.isNotEmpty() -> "没有匹配的策略组或节点"
                            selectedSourceIds?.isEmpty() == true -> "请点击右上角选择仓库源"
                            else -> "暂无可用节点"
                        })
                    }
                }
                items(members, key = { it }) { tag ->
                    val child = pool.groups[tag]
                    val node = pool.nodes[tag]
                    val selector = checkNotNull(group).tag
                    val selected = choices[selector] == tag
                    val details = child != null && !child.automatic
                    val title = child?.title ?: node?.getDisplayName().orEmpty()
                    val colors = MaterialTheme.colorScheme
                    Surface(shape = RoundedCornerShape(18.dp),
                        color = if (selected) colors.secondaryContainer else colors.surface) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val select = { screenState.selectPolicy(pool.path(selector, tag)) }
                            RadioButton(selected, onClick = select)
                            Row(Modifier.weight(1f).clickable(role = Role.Button,
                                onClickLabel = if (details) "查看$title" else "选择$title",
                                onClick = { if (details) page = tag else select() }
                            ).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                val continent = CountryContinent.entries.firstOrNull { tag == "policy-continent-${it.name}" }
                                if (continent != null) ContinentIcon(continent)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val subtitle = if (node != null) {
                                        "${node.nodeListProtocolLabel()} · ${node.getConnectionGroupName()}"
                                    } else {
                                        val count = if (child?.automatic == true || tag == GLOBAL_MANUAL) child?.members?.size
                                            else pool.groups["$tag-auto"]?.members?.size
                                        val chosen = current?.exit(tag)?.getDisplayName()
                                        "${count ?: 0} 个节点" + (chosen?.let { " · $it" } ?: "")
                                    }
                                    Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (details) {
                                IconButton(onClick = { page = tag }) {
                                    Icon(Icons.Rounded.ChevronRight, "查看${title}详情")
                                }
                            } else if (node != null) {
                                val delay = if (current != null) current.delays[tag] else node.urlTestLatency.takeIf { it > 0 }
                                TextButton(onClick = { screenState.measure(tag) }, enabled = current?.reachable == true) {
                                    Text(when {
                                        delay != null -> "$delay ms"
                                        current?.unavailable?.contains(tag) == true -> "不可用"
                                        current != null -> "测速"
                                        else -> "未测试"
                                    })
                                }
                            }
                        }
                    }
                }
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
                        screenState.setCountryGroupingSourceIds(draftSourceIds)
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
private fun ContinentIcon(continent: CountryContinent) {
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
    Box(Modifier.size(42.dp).background(tint.copy(alpha = if (dark) 0.22f else 0.12f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center) {
        if (map == null) Text("🌐", fontSize = 24.sp)
        else Icon(painterResource(map), null, Modifier.size(32.dp), tint = tint)
    }
}
