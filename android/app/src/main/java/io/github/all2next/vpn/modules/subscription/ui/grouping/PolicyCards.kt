package io.github.all2next.vpn.modules.subscription.ui.grouping

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.R
import io.github.all2next.vpn.modules.node.api.CountryContinent
import io.github.all2next.vpn.shared.model.GLOBAL_MANUAL
import io.github.all2next.vpn.shared.model.GLOBAL_SELECTOR
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.PolicyGroup
import io.github.all2next.vpn.shared.util.CountryCodeResolver

private val ColorScheme.raisedCard
    get() = if (surface.luminance() < 0.5f) surfaceContainerHigh else surfaceContainerLowest

@Composable
internal fun PolicyHeader(
    group: PolicyGroup,
    selectedName: String?,
    expanded: Boolean,
    pinned: Boolean,
    testing: Boolean,
    canTest: Boolean,
    onToggle: () -> Unit,
    onLocate: () -> Unit,
    onTest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val bottom = if (expanded && !pinned) 0.dp else 24.dp
    val action = if (expanded) "收起" else "展开"
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "策略组箭头")
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(24.dp, 24.dp, bottom, bottom),
        color = colors.surface,
        shadowElevation = if (pinned) 3.dp else 0.dp
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClickLabel = action, onClick = onToggle)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PolicyGroupIcon(group.tag, group.title, size = 40.dp, corner = 14.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    group.title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (selectedName != null) {
                    Text(
                        selectedName, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (expanded) {
                Row(Modifier.clip(CircleShape).background(colors.surfaceContainerHigh)) {
                    PolicyAction("定位${group.title}当前成员", selectedName != null, onLocate) {
                        Icon(Icons.Rounded.MyLocation, null, Modifier.size(19.dp))
                    }
                    PolicyAction("测速${group.title}", canTest, onTest) {
                        if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Bolt, null, Modifier.size(21.dp))
                    }
                }
            } else {
                Text(group.typeLabel, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Box(Modifier.clip(CircleShape).background(colors.surfaceContainerHigh)) {
                PolicyAction("$action${group.title}", true, onToggle) {
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(22.dp).rotate(rotation))
                }
            }
        }
    }
}

@Composable
internal fun PolicyGroupIcon(tag: String, title: String, size: Dp = 40.dp, corner: Dp = 14.dp) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val automatic = tag.endsWith("-auto")
    val materialIcon = when {
        tag == GLOBAL_SELECTOR || tag == GLOBAL_MANUAL -> Icons.Rounded.Public
        automatic -> Icons.Rounded.Autorenew
        else -> null
    }
    if (materialIcon != null) {
        val tint = if (automatic) colors.tertiary else colors.primary
        Box(
            Modifier.size(size).background(tint.copy(alpha = if (dark) 0.22f else 0.12f), RoundedCornerShape(corner)),
            contentAlignment = Alignment.Center
        ) {
            Icon(materialIcon, null, Modifier.size(size * 0.6f), tint = tint)
        }
        return
    }
    val continent = tag.takeIf { it.startsWith("policy-continent-") }
        ?.removePrefix("policy-continent-")?.let { name -> CountryContinent.entries.firstOrNull { it.name == name } }
    if (continent != null) {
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
        Box(
            Modifier.size(size).background(tint.copy(alpha = if (dark) 0.22f else 0.12f), RoundedCornerShape(corner)),
            contentAlignment = Alignment.Center
        ) {
            if (map == null) Text("🌐", fontSize = if (size >= 40.dp) 24.sp else 18.sp)
            else Icon(painterResource(map), continent.title, Modifier.size(size * 0.78f), tint = tint)
        }
        return
    }
    val code = tag.takeIf { it.startsWith("policy-country-") }?.removePrefix("policy-country-")
        ?.takeIf { it.length == 2 && it.all(Char::isLetter) }
    if (code != null) {
        val marker = when {
            code == Node.UNKNOWN_COUNTRY -> "🌐"
            code == "TW" -> "TW"
            else -> CountryCodeResolver.flagEmoji(code) ?: "🌐"
        }
        Box(
            Modifier.size(size).background(colors.raisedCard, RoundedCornerShape(corner)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                marker,
                fontSize = when {
                    code == "TW" -> if (size >= 40.dp) 15.sp else 11.sp
                    size >= 40.dp -> 24.sp
                    else -> 18.sp
                },
                fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant
            )
        }
        return
    }
    Box(
        Modifier.size(size).background(colors.raisedCard, RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            title.firstOrNull(Char::isLetterOrDigit)?.uppercase().orEmpty(),
            fontSize = if (size >= 40.dp) 17.sp else 13.sp,
            fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun PolicyAction(label: String, enabled: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(36.dp).semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides color.copy(alpha = if (enabled) 1f else 0.38f), content = icon)
    }
}

@Composable
internal fun PolicyMemberCard(
    modifier: Modifier,
    name: String,
    type: String,
    iconTag: String? = null,
    isSelected: Boolean,
    delay: Int?,
    testing: Boolean,
    canTest: Boolean,
    onSelect: () -> Unit,
    onTest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(colors.raisedCard)
            .selectable(isSelected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 12.dp, end = 12.dp, top = 10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (iconTag != null) PolicyGroupIcon(iconTag, name, size = 30.dp, corner = 10.dp)
            Text(
                name, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 20.sp,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (isSelected) {
                Icon(
                    Icons.Rounded.Check, null, Modifier.size(22.dp).background(colors.primary, CircleShape)
                        .padding(3.dp), tint = colors.onPrimary
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                type, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 18.sp,
                color = colors.onSurface.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Box(
                Modifier.sizeIn(minWidth = 36.dp, minHeight = 36.dp)
                    .semantics { contentDescription = "测速 $name" }
                    .clickable(enabled = canTest && !testing, role = Role.Button, onClick = onTest),
                contentAlignment = Alignment.CenterEnd
            ) {
                when {
                    testing -> CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                    delay == null -> Icon(Icons.Rounded.Bolt, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
                    else -> Text(
                        if (delay > 0) "$delay ms" else "不可用",
                        color = when {
                            delay <= 0 -> colors.error
                            delay < 600 -> colors.primary
                            else -> colors.tertiary
                        },
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
