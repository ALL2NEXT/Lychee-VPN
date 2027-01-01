package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.shared.model.ConnectionGroup
import io.github.all2next.vpn.shared.model.GLOBAL_REGION_CODE
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeGroupKey
import io.github.all2next.vpn.shared.util.CountryCodeResolver

private val ColorScheme.groupRaisedCard
    get() = if (surface.luminance() < 0.5f) surfaceContainerHigh else surfaceContainerLowest

@Composable
internal fun ConnectionGroupHeader(
    group: ConnectionGroup,
    selectedName: String?,
    automatic: Boolean,
    expanded: Boolean,
    collapsible: Boolean,
    pinned: Boolean,
    testing: Boolean,
    canTest: Boolean,
    active: Boolean,
    onSelectGroup: () -> Unit,
    onAutomaticChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onLocate: () -> Unit,
    onTest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val bottom = if (collapsible && expanded && !pinned) 0.dp else 24.dp
    val action = if (expanded) "收起" else "展开"
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "connection-group-arrow"
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(24.dp, 24.dp, bottom, bottom),
        color = colors.surface,
        shadowElevation = if (pinned) 3.dp else 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f)
                    .clickable(role = Role.Button, onClick = onSelectGroup)
                    .semantics { selected = active }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectionGroupIcon(group.key, group.name, size = 40.dp, corner = 14.dp)
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (active) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "当前连接分组",
                                modifier = Modifier.size(17.dp),
                                tint = colors.primary
                            )
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            group.name,
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    selectedName?.takeIf(String::isNotBlank)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    "URLTest",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
                Switch(
                    checked = automatic,
                    onCheckedChange = onAutomaticChange,
                    modifier = Modifier.semantics {
                        contentDescription = "切换${group.name} URLTest"
                    }
                )
            }
            if (collapsible && expanded) {
                Row(Modifier.background(colors.surfaceContainerHigh, CircleShape)) {
                    GroupAction("定位${group.name}当前节点", selectedName != null, onLocate) {
                        Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp))
                    }
                    GroupAction("测速${group.name}", canTest, onTest) {
                        if (testing) {
                            CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Bolt, null, Modifier.size(20.dp))
                        }
                    }
                }
            }
            if (collapsible) {
                Spacer(Modifier.width(4.dp))
                Box(Modifier.background(colors.surfaceContainerHigh, CircleShape)) {
                    GroupAction("$action${group.name}", true, onToggle) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            null,
                            Modifier.size(22.dp).rotate(rotation)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConnectionGroupIcon(
    key: NodeGroupKey,
    title: String,
    size: Dp = 40.dp,
    corner: Dp = 14.dp
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val region = key as? NodeGroupKey.Region
    val materialIcon = when {
        region?.regionCode == GLOBAL_REGION_CODE -> Icons.Rounded.Public
        key is NodeGroupKey.Subscription -> Icons.Rounded.CloudDownload
        key is NodeGroupKey.Imported -> Icons.Rounded.Folder
        else -> null
    }
    if (materialIcon != null) {
        Box(
            Modifier.size(size).background(
                colors.primary.copy(alpha = if (dark) 0.22f else 0.12f),
                RoundedCornerShape(corner)
            ),
            contentAlignment = Alignment.Center
        ) {
            Icon(materialIcon, null, Modifier.size(size * 0.58f), tint = colors.primary)
        }
        return
    }
    val code = region?.regionCode
    val marker = when {
        code == null -> null
        code == Node.UNKNOWN_COUNTRY -> "?"
        code == "TW" -> "TW"
        else -> CountryCodeResolver.flagEmoji(code)
    }
    Box(
        Modifier.size(size).background(colors.groupRaisedCard, RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            marker ?: title.firstOrNull(Char::isLetterOrDigit)?.uppercase().orEmpty(),
            fontSize = when {
                code == "TW" -> if (size >= 40.dp) 15.sp else 11.sp
                marker != null && size >= 40.dp -> 24.sp
                else -> 17.sp
            },
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun GroupAction(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Box(
        Modifier.size(36.dp)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface.copy(
                alpha = if (enabled) 1f else 0.38f
            ),
            content = icon
        )
    }
}

@Composable
internal fun ConnectionNodeCard(
    modifier: Modifier,
    name: String,
    type: String,
    isSelected: Boolean,
    delay: Int?,
    testing: Boolean,
    canTest: Boolean,
    onSelect: () -> Unit,
    onTest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.clipAndBackground(colors.groupRaisedCard)
            .selectable(isSelected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 12.dp, end = 12.dp, top = 10.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                name,
                Modifier.weight(1f),
                fontSize = 15.sp,
                lineHeight = 20.sp,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (isSelected) {
                Icon(
                    Icons.Rounded.Check,
                    null,
                    Modifier.size(22.dp).background(colors.primary, CircleShape).padding(3.dp),
                    tint = colors.onPrimary
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                type,
                Modifier.weight(1f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurface.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                Modifier.size(36.dp)
                    .semantics { contentDescription = "测速 $name" }
                    .clickable(enabled = canTest && !testing, role = Role.Button, onClick = onTest),
                contentAlignment = Alignment.CenterEnd
            ) {
                when {
                    testing -> CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                    delay == null -> Icon(
                        Icons.Rounded.Bolt,
                        null,
                        Modifier.size(16.dp),
                        tint = colors.onSurfaceVariant
                    )
                    else -> Text(
                        if (delay > 0) "$delay ms" else "不可用",
                        color = when {
                            delay <= 0 -> colors.error
                            delay < 600 -> colors.primary
                            else -> colors.tertiary
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun Modifier.clipAndBackground(color: androidx.compose.ui.graphics.Color): Modifier =
    this.then(
        Modifier.background(color, RoundedCornerShape(20.dp))
    )
