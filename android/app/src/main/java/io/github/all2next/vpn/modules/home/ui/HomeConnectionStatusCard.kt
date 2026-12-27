package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.home.data.IpAddressType
import io.github.all2next.vpn.modules.home.data.IpQualityLevel
import io.github.all2next.vpn.shared.model.VpnState
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
internal fun HomeConnectionStatusCard(
    vpnState: VpnState,
    connectedSince: Long?,
    ip: HomeCurrentIp,
    ipDetectionEnabled: Boolean,
    onPowerClick: () -> Unit,
    modifier: Modifier = Modifier,
    canConnect: Boolean = true,
    now: () -> Long = System::currentTimeMillis,
) {
    val colors = MaterialTheme.colorScheme
    val status = statusPresentation(vpnState)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.surface,
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Outlined.Sensors,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = colors.primary,
                )
                Text(
                    text = "运行状态",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                StatusChip(status.label, status.container, status.content, active = vpnState == VpnState.CONNECTED)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    ExitIpSummary(
                        ip = ip,
                        enabled = ipDetectionEnabled,
                        active = vpnState == VpnState.CONNECTED,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        StatusMetric(
                            label = "运行时长",
                            value = if (vpnState == VpnState.CONNECTED) {
                                connectedDuration(connectedSince, vpnState, now)
                            } else {
                                "—"
                            },
                            modifier = Modifier.weight(0.85f),
                        )
                        StatusMetric(
                            label = "组织",
                            value = organizationOf(ip),
                            modifier = Modifier.weight(1.15f),
                        )
                    }
                }
                ConnectionPowerButton(vpnState, canConnect, onPowerClick)
            }
        }
    }
}

@Composable
private fun ExitIpSummary(
    ip: HomeCurrentIp,
    enabled: Boolean,
    active: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val checking = enabled && (ip.snapshot.status == IpAddressDetectionStatus.CHECKING || ip.qualityLoading)
    val countryCode = CountryCodeResolver.normalizeRegionCode(ip.metadata?.country)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CountryFlagBadge(countryCode, checking)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = "当前公网 IP",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
            val failed = enabled && ip.address == null &&
                ip.snapshot.status in setOf(
                    IpAddressDetectionStatus.FAILED,
                    IpAddressDetectionStatus.TIMED_OUT,
                )
            val addressText = publicIpText(ip, enabled)
            BasicText(
                text = addressText,
                style = MaterialTheme.typography.titleLarge.copy(
                    color = when {
                        failed -> colors.error
                        active -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.sp,
                ),
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 23.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    IpTypeAndQuality(ip, enabled)
}

@Composable
private fun CountryFlagBadge(code: String?, checking: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            color = colors.surfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                val flag = CountryCodeResolver.flagEmoji(code)
                if (flag != null) {
                    Text(flag, fontSize = 25.sp, lineHeight = 28.sp)
                } else {
                    Icon(
                        Icons.Outlined.Public,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
        }
        if (checking) {
            CircularProgressIndicator(
                modifier = Modifier.size(48.dp),
                strokeWidth = 2.dp,
                color = colors.primary,
                trackColor = Color.Transparent,
            )
        }
    }
}

@Composable
private fun IpTypeAndQuality(ip: HomeCurrentIp, enabled: Boolean) {
    val quality = ip.quality
    when {
        !enabled -> IpInfoChip("IP 检测已关闭", "未启用公网 IP 检测")
        quality != null -> {
            val level = quality.level
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IpInfoChip(
                    label = quality.type.shortLabel(),
                    semanticLabel = "IP 类型：${quality.type.label()}",
                )
                IpInfoChip(
                    label = level?.shortLabel() ?: "未评级",
                    semanticLabel = "IP 质量：${level?.label() ?: "未评级"}",
                    containerColor = level?.containerColor() ?: MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = level?.contentColor() ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ip.qualityLoading || ip.snapshot.status == IpAddressDetectionStatus.CHECKING ->
            IpInfoChip("类型检测中", "正在检测 IP 类型和质量")
        ip.address != null -> IpInfoChip("类型未知", "IP 类型未知")
        else -> IpInfoChip("类型未检测", "尚未检测 IP 类型")
    }
}

@Composable
private fun IpInfoChip(
    label: String,
    semanticLabel: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Surface(
        modifier = Modifier
            .heightIn(min = 26.dp)
            .semantics { contentDescription = semanticLabel },
        shape = RoundedCornerShape(50),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StatusChip(
    label: String,
    containerColor: Color,
    contentColor: Color,
    active: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .background(contentColor.copy(alpha = if (active) 1f else 0.55f), CircleShape)
            )
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StatusMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConnectionPowerButton(
    vpnState: VpnState,
    canConnect: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val transitional = vpnState == VpnState.PREPARING ||
        vpnState == VpnState.CONNECTING ||
        vpnState == VpnState.DISCONNECTING
    val label = when (vpnState) {
        VpnState.DISCONNECTED -> "连接"
        VpnState.PREPARING, VpnState.CONNECTING -> "取消连接"
        VpnState.CONNECTED -> "断开连接"
        VpnState.DISCONNECTING -> "正在断开"
    }
    val container = when (vpnState) {
        VpnState.CONNECTED -> colors.primary
        VpnState.PREPARING, VpnState.CONNECTING -> colors.secondaryContainer
        VpnState.DISCONNECTING -> colors.surfaceVariant
        VpnState.DISCONNECTED -> colors.primaryContainer
    }
    val content = when (vpnState) {
        VpnState.CONNECTED -> colors.onPrimary
        VpnState.PREPARING, VpnState.CONNECTING -> colors.onSecondaryContainer
        VpnState.DISCONNECTING -> colors.onSurfaceVariant
        VpnState.DISCONNECTED -> colors.onPrimaryContainer
    }
    Surface(
        onClick = onClick,
        enabled = vpnState != VpnState.DISCONNECTING && (vpnState != VpnState.DISCONNECTED || canConnect),
        modifier = Modifier
            .size(96.dp)
            .semantics { contentDescription = label },
        shape = CircleShape,
        color = container,
        contentColor = content,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = if (vpnState == VpnState.CONNECTED) 0f else 0.28f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (transitional) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 3.dp,
                    color = content,
                    trackColor = content.copy(alpha = 0.2f),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    modifier = Modifier.size(42.dp),
                )
            }
        }
    }
}

private data class StatusPresentation(
    val label: String,
    val container: Color,
    val content: Color,
)

@Composable
private fun statusPresentation(state: VpnState): StatusPresentation {
    val colors = MaterialTheme.colorScheme
    return when (state) {
        VpnState.CONNECTED -> StatusPresentation("运行中", colors.primaryContainer, colors.onPrimaryContainer)
        VpnState.PREPARING -> StatusPresentation("准备连接", colors.secondaryContainer, colors.onSecondaryContainer)
        VpnState.CONNECTING -> StatusPresentation("连接中", colors.secondaryContainer, colors.onSecondaryContainer)
        VpnState.DISCONNECTING -> StatusPresentation("断开中", colors.surfaceVariant, colors.onSurfaceVariant)
        VpnState.DISCONNECTED -> StatusPresentation("未连接", colors.surfaceVariant, colors.onSurfaceVariant)
    }
}

@Composable
private fun connectedDuration(
    connectedSince: Long?,
    vpnState: VpnState,
    now: () -> Long,
): String {
    val elapsed by produceState(
        initialValue = connectedSince?.let { (now() - it).coerceAtLeast(0L) } ?: 0L,
        connectedSince,
        vpnState,
    ) {
        if (vpnState == VpnState.CONNECTED && connectedSince != null) {
            while (true) {
                value = (now() - connectedSince).coerceAtLeast(0L)
                delay(1_000L)
            }
        } else {
            value = 0L
        }
    }
    return formatConnectedDuration(elapsed)
}

internal fun formatConnectedDuration(elapsedMillis: Long): String {
    val totalSeconds = (elapsedMillis.coerceAtLeast(0L) / 1_000L)
    val hours = totalSeconds / 3_600L
    val minutes = totalSeconds % 3_600L / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
}

private fun publicIpText(ip: HomeCurrentIp, enabled: Boolean): String = when {
    !enabled -> "未检测"
    ip.address != null -> ip.address
    ip.snapshot.status == IpAddressDetectionStatus.CHECKING -> "检测中…"
    ip.snapshot.status == IpAddressDetectionStatus.NOT_CHECKED -> "未检测"
    ip.snapshot.status == IpAddressDetectionStatus.TIMED_OUT -> "检测超时"
    ip.snapshot.status == IpAddressDetectionStatus.FAILED -> "检测失败"
    else -> "未检测"
}

private fun organizationOf(ip: HomeCurrentIp): String {
    val organization = ip.metadata?.organization?.trim()?.takeIf(String::isNotEmpty)
        ?: ip.quality?.organization?.trim()?.takeIf(String::isNotEmpty)
    return organization
        ?: ip.quality?.asn?.let { "AS$it" }
        ?: ip.metadata?.asn?.let { "AS$it" }
        ?: "—"
}

private fun IpAddressType.label(): String = when (this) {
    IpAddressType.RESIDENTIAL -> "住宅"
    IpAddressType.MOBILE -> "移动"
    IpAddressType.BUSINESS -> "商业"
    IpAddressType.HOSTING -> "机房"
}

private fun IpAddressType.shortLabel(): String = when (this) {
    IpAddressType.RESIDENTIAL -> "住宅"
    IpAddressType.MOBILE -> "移动"
    IpAddressType.BUSINESS -> "商业"
    IpAddressType.HOSTING -> "机房"
}

private fun IpQualityLevel.label(): String = when (this) {
    IpQualityLevel.GOOD -> "优质"
    IpQualityLevel.NORMAL -> "一般"
    IpQualityLevel.RISKY -> "风险"
}

private fun IpQualityLevel.shortLabel(): String = label()

@Composable
private fun IpQualityLevel.containerColor(): Color = when (this) {
    IpQualityLevel.GOOD -> MaterialTheme.colorScheme.primaryContainer
    IpQualityLevel.NORMAL -> MaterialTheme.colorScheme.tertiaryContainer
    IpQualityLevel.RISKY -> MaterialTheme.colorScheme.errorContainer
}

@Composable
private fun IpQualityLevel.contentColor(): Color = when (this) {
    IpQualityLevel.GOOD -> MaterialTheme.colorScheme.onPrimaryContainer
    IpQualityLevel.NORMAL -> MaterialTheme.colorScheme.onTertiaryContainer
    IpQualityLevel.RISKY -> MaterialTheme.colorScheme.onErrorContainer
}
