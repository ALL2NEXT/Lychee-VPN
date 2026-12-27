package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.ui.AppScreenScaffold
import io.github.all2next.vpn.shared.ui.MainTabTitleStyle

@Composable
internal fun GroupListLayout(
    title: String,
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    showBack: Boolean = false,
    filterLabel: String? = null,
    filtered: Boolean = false,
    onFilter: (() -> Unit)? = null,
    onCreateGroup: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    AppScreenScaffold(
        title = title,
        titleStyle = MainTabTitleStyle,
        onBack = onBack,
        showBackNavigation = showBack,
        contentPadding = PaddingValues(horizontal = 16.dp),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        actions = {
            if (onFilter != null && filterLabel != null) {
                val description = if (filtered) "$filterLabel，已筛选" else filterLabel
                TextButton(
                    onClick = onFilter,
                    modifier = Modifier.semantics { contentDescription = description },
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(
                        Icons.Rounded.Subscriptions,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(filterLabel, style = MaterialTheme.typography.labelLarge)
                    if (filtered) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(6.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                        )
                    }
                }
            }
            if (onCreateGroup != null) {
                IconButton(onClick = onCreateGroup) {
                    Icon(Icons.Rounded.Add, "新建分组", Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    ) {
        Column(Modifier.fillMaxSize()) {
            GroupSearchField(query, placeholder, onQueryChange)
            Box(Modifier.weight(1f)) { content() }
        }
    }
}

@Composable
internal fun GroupSearchField(query: String, placeholder: String, onQueryChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val cancel = {
        focus.clearFocus()
        onQueryChange("")
    }
    BackHandler(enabled = focused || query.isNotEmpty(), onBack = cancel)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            query, onQueryChange,
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused }
                .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                .heightIn(min = 40.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { input ->
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(21.dp), tint = colors.onSurfaceVariant)
                    Box(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp)) {
                        if (query.isEmpty()) Text(placeholder, color = colors.onSurfaceVariant, maxLines = 1)
                        input()
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Cancel, "清除搜索", Modifier.size(19.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        )
        if (focused || query.isNotEmpty()) {
            Text("取消", Modifier.clickable(role = Role.Button, onClick = cancel)
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp), color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun GroupTypeHeader(title: String, count: Int, expanded: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
        .padding(start = 14.dp, end = 12.dp, top = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(title, color = muted, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        Text(count.toString(), Modifier.weight(1f).padding(start = 7.dp), color = muted, fontSize = 13.sp)
        if (enabled) Icon(if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.ChevronRight,
            if (expanded) "收起$title" else "展开$title", Modifier.size(20.dp), tint = muted)
    }
}

@Composable
internal fun GroupListItem(index: Int, size: Int, isSelected: Boolean, content: @Composable () -> Unit) {
    val top = if (index == 0) 16.dp else 0.dp
    val bottom = if (index == size - 1) 16.dp else 0.dp
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
        .background(colors.surface).semantics { selected = isSelected }) {
        content()
        if (index < size - 1) {
            HorizontalDivider(Modifier.padding(start = 64.dp), thickness = 0.5.dp, color = colors.outlineVariant)
        }
    }
}
