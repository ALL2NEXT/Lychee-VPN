package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.node.api.NodeTestResult
import io.github.all2next.vpn.shared.model.AUTO_OUTBOUND_TAG
import io.github.all2next.vpn.shared.model.ConnectionPool
import io.github.all2next.vpn.shared.model.ConnectionRuntime
import io.github.all2next.vpn.shared.model.ConnectionTarget
import io.github.all2next.vpn.shared.model.outboundTag

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeNodeSheet(
    pool: ConnectionPool,
    runtime: ConnectionRuntime?,
    results: Map<String, NodeTestResult>,
    testing: Boolean,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (ConnectionTarget) -> Unit,
) {
    val group = pool.group ?: return
    val selected = runtime?.selectorTarget ?: pool.defaultSelectorTarget
    val exit = runtime?.takeIf { it.automatic }?.exit()
    fun latency(tag: String): Int? {
        val node = pool.nodes[tag] ?: return null
        val measured = results[node.id]?.urlTestLatency ?: node.urlTestLatency
        return when {
            measured != -1 -> measured
            runtime != null && tag in runtime.unavailable -> -2
            else -> runtime?.delays?.get(tag)
        }
    }

    var search by remember(group) { mutableStateOf("") }
    var searching by remember(group) { mutableStateOf(false) }
    val searchable = pool.nodes.size >= 8
    val entries = remember(pool.nodes, search, searchable) {
        val query = if (searchable) search.trim() else ""
        pool.nodes.entries.filter { (_, node) ->
            query.isEmpty() || node.name.contains(query, ignoreCase = true)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
            if (searchable && searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).padding(bottom = 6.dp),
                    placeholder = { Text("搜索节点") },
                    trailingIcon = {
                        IconButton(onClick = { search = ""; searching = false }) {
                            Icon(Icons.Outlined.Close, "退出搜索")
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
            } else {
                Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pool.groupName, Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = onTest, enabled = !testing) {
                        if (testing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.Speed, null, Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("URLTest")
                    }
                    if (searchable) {
                        IconButton(onClick = { searching = true }) {
                            Icon(Icons.Outlined.Search, "搜索节点")
                        }
                    }
                }
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NodeOption(
                    title = exit?.let { "自动选择 · ${it.getDisplayName()}" } ?: "自动选择",
                    selected = selected == AUTO_OUTBOUND_TAG,
                    delay = exit?.let { latency(it.outboundTag) },
                    onClick = { onSelect(ConnectionTarget(group, automatic = true)) }
                )
                if (entries.isEmpty()) {
                    Text("没有匹配的节点", Modifier.padding(12.dp))
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.key }) { (tag, node) ->
                        NodeOption(
                            title = "${node.getRegionMarker()} ${node.getDisplayName()}",
                            selected = selected == tag,
                            delay = latency(tag),
                            onClick = { onSelect(ConnectionTarget(group, node.id, automatic = false)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NodeOption(
    title: String,
    selected: Boolean,
    delay: Int?,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (selected) colors.primaryContainer else colors.surfaceContainerHigh
    Surface(
        color = background,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
                .heightIn(min = 48.dp).padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (delay != null && delay != -1) {
                    val dark = background.luminance() < 0.5f
                    Text(
                        text = if (delay > 0) "$delay ms" else "失败",
                        color = when (delay) {
                            in 1..199 -> if (dark) Color(0xFF69DB91) else Color(0xFF087438)
                            in 200..499 -> if (dark) Color(0xFFFFD95A) else Color(0xFF946C00)
                            else -> if (dark) Color(0xFFFF8585) else Color(0xFFC62828)
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(16.dp))
        }
    }
}
