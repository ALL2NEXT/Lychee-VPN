package io.github.all2next.vpn.modules.node.testing.ui

import io.github.all2next.vpn.shared.model.IpLookupSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Router
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.shared.model.IpAddressProbeSource
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import io.github.all2next.vpn.shared.ui.components.SettingsListSwitchRow

internal enum class AddressSection(val title: String, val icon: ImageVector) {
    IP("IP 地址检测", Icons.Outlined.Router),
    REGION("地区检测", Icons.Outlined.Public),
    ASN("ASN 及厂商检测", Icons.Outlined.Dns)
}

@Composable
internal fun IpAddressTestSettingsEditorContent(
    section: AddressSection?,
    onOpen: (AddressSection) -> Unit,
    entry: Boolean,
    settings: IpAddressTestSettings,
    modifier: Modifier = Modifier,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (section == null) {
            AddressSection.entries.forEach { item ->
                SettingsListRow(icon = item.icon, title = item.title, subtitle = "", onClick = { onOpen(item) })
            }
            return@Column
        }
        val fields = if (entry) settings.entry else settings.exit
        fun update(value: IpLookupSettings) {
            onSettingsChange(if (entry) settings.copy(entry = value) else settings.copy(exit = value))
        }
        @Composable
        fun toggle(title: String, checked: Boolean, change: (Boolean) -> IpLookupSettings) {
            SettingsListSwitchRow(section.icon, title, "", checked) { update(change(it)) }
        }
        when (section) {
            AddressSection.IP -> {
                AddressProbeSettings(entry, settings, onSettingsChange)
                SettingsListSectionHeader("首页展示")
                toggle("优先展示 IPv6", fields.preferIpv6) { fields.copy(preferIpv6 = it) }
            }
            AddressSection.REGION -> toggle("远程地区查询（ipwho.is）", fields.region) {
                fields.copy(region = it)
            }
            AddressSection.ASN -> toggle("远程 ASN 及组织查询（ipwho.is）", fields.asn) {
                fields.copy(asn = it)
            }
        }
    }
}

@Composable
private fun AddressProbeSettings(
    entry: Boolean,
    settings: IpAddressTestSettings,
    onSettingsChange: (IpAddressTestSettings) -> Unit
) {
    SettingsListSectionHeader("地址类型")
    SettingsListSwitchRow(
        icon = Icons.Outlined.Public,
        title = "IPv4（入口和出口共用）",
        subtitle = "",
        checked = settings.ipv4Enabled,
        onCheckedChange = { enabled ->
            onSettingsChange(settings.withIpv4Enabled(enabled))
        }
    )
    SettingsListSwitchRow(
        icon = Icons.Outlined.Public,
        title = "IPv6（入口和出口共用）",
        subtitle = "",
        checked = settings.ipv6Enabled,
        onCheckedChange = { enabled ->
            onSettingsChange(settings.withIpv6Enabled(enabled))
        }
    )

    if (!entry) {
        SettingsListSectionHeader("原始和出口探针")
        SourceRows(
            settings.probeOrder, IpAddressProbeSource::displayName, settings.enabledProbeSources::contains,
            onOrder = { onSettingsChange(settings.copy(probeOrder = it)) }
        ) { source, enabled ->
            onSettingsChange(settings.withProbeSourceEnabled(source, enabled))
        }
    }

    SliderInput(
        "超时（入口和出口共用）",
        settings.timeoutSeconds * 1_000L,
        IpAddressTestSettings.MIN_TIMEOUT_SECONDS * 1_000L..
            IpAddressTestSettings.MAX_TIMEOUT_SECONDS * 1_000L step 1_000L
    ) { value ->
        onSettingsChange(settings.copy(timeoutSeconds = (value / 1_000L).toInt()))
    }
}

@Composable
private fun <T : Enum<T>> SourceRows(
    sources: List<T>,
    title: (T) -> String,
    checked: (T) -> Boolean,
    onOrder: (List<T>) -> Unit,
    onToggle: (T, Boolean) -> Unit
) {
    var order by remember(sources) { mutableStateOf(sources) }
    var dragged by remember { mutableStateOf<T?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(sources)
    val save by rememberUpdatedState(onOrder)

    fun move(source: T, target: Int) {
        order = order.toMutableList().apply {
            remove(source)
            add(target, source)
        }
    }
    fun finish(cancelled: Boolean) {
        dragged = null
        offset = 0f
        if (cancelled) order = current
        else if (order != current) save(order)
    }
    Column {
        order.forEachIndexed { index, source ->
            key(source) {
                val active = dragged == source
                Surface(
                    color = if (active) MaterialTheme.colorScheme.surfaceContainerHigh
                        else androidx.compose.ui.graphics.Color.Transparent,
                    shadowElevation = if (active) 4.dp else 0.dp,
                    modifier = Modifier.height(76.dp).zIndex(if (active) 1f else 0f)
                        .graphicsLayer { translationY = if (active) offset else 0f }
                        .semantics {
                            customActions = buildList {
                                if (index > 0) add(CustomAccessibilityAction("上移") {
                                    move(source, index - 1)
                                    finish(false)
                                    true
                                })
                                if (index < order.lastIndex) add(CustomAccessibilityAction("下移") {
                                    move(source, index + 1)
                                    finish(false)
                                    true
                                })
                            }
                        }
                        .pointerInput(source) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragged = source },
                                onDragCancel = { finish(true) },
                                onDragEnd = { finish(false) },
                                onDrag = { change, delta ->
                                    change.consume()
                                    val from = order.indexOf(source)
                                    val height = size.height.toFloat()
                                    offset = (offset + delta.y).coerceIn(-from * height, (order.lastIndex - from) * height)
                                    val to = from + (offset / height).roundToInt()
                                    if (to != from) {
                                        offset -= (to - from) * height
                                        move(source, to)
                                    }
                                }
                            )
                        }
                ) {
                    SettingsListSwitchRow(
                        Icons.Outlined.DragIndicator, title(source), "", checked(source)
                    ) { enabled -> onToggle(source, enabled) }
                }
            }
        }
    }
}
