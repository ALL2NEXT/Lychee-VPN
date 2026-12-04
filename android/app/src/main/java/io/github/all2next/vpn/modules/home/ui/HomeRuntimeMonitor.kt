package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.all2next.vpn.modules.connection.api.RUNTIME_TRAFFIC_WINDOW_MILLIS
import io.github.all2next.vpn.modules.connection.api.RuntimeMonitorState
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficPoint
import io.github.all2next.vpn.modules.connection.api.RuntimeTrafficTrend
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow

@Composable
internal fun HomeRuntimeMonitor(flow: StateFlow<RuntimeMonitorState>) {
    val state by flow.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TrafficColumn(
                upload = true,
                speed = state.trafficRate?.uploadBytesPerSecond,
                trend = state.trafficTrend,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
            TrafficColumn(
                upload = false,
                speed = state.trafficRate?.downloadBytesPerSecond,
                trend = state.trafficTrend,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ResourceMetric(
                Icons.Outlined.DeveloperBoard, "CPU",
                state.cpuPercent?.let { String.format(locale, "%.1f%%", it) },
                Modifier.weight(1f)
            )
            ResourceMetric(
                Icons.Outlined.Memory, "内存",
                state.memoryPssBytes?.let { String.format(locale, "%.1f MiB", it / 1_048_576.0) },
                Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun TrafficColumn(
    upload: Boolean,
    speed: Double?,
    trend: RuntimeTrafficTrend,
    color: Color,
    modifier: Modifier
) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT
    val (value, unit) = remember(speed, locale) { speed?.toDisplayRate(locale) ?: ("—" to "B/s") }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                if (upload) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                contentDescription = if (upload) "上传" else "下载",
                modifier = Modifier.size(20.dp),
                tint = color
            )
            Column {
                Text(
                    value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "'tnum'"),
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TrafficTrend(trend, upload, color)
    }
}

@Composable
private fun ResourceMetric(icon: ImageVector, label: String, value: String?, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value ?: "不可用",
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "'tnum'"),
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun TrafficTrend(trend: RuntimeTrafficTrend, upload: Boolean, color: Color) {
    val modifier = Modifier.fillMaxWidth().height(48.dp)
    val points = trend.points
    if (points.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.CenterStart) {
            Text("暂无数据", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val peak = remember(points, upload) {
        val rates = points.map { it.speed(upload) }.sorted()
        // Use the 90th percentile once several points are available, so one burst has limited effect.
        rates[if (rates.size < 4) rates.lastIndex else rates.lastIndex * 9 / 10]
    }
    val range = remember { TrendRange() }
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val inset = stroke / 2
        val upperBound = range.update(peak, trend.elapsedMillis)
        val line = Path()
        var segment: Long? = null
        var singleton: Offset? = null
        for (point in points) {
            val age = trend.elapsedMillis - point.elapsedMillis
            val x = inset + (size.width - stroke) * (1 - age.toFloat() / RUNTIME_TRAFFIC_WINDOW_MILLIS).coerceIn(0f, 1f)
            val y = size.height - inset - (size.height - stroke) * (point.speed(upload) / upperBound).coerceIn(0.0, 1.0).toFloat()
            if (point.segment != segment) {
                singleton?.let { drawCircle(color, radius = inset, center = it) }
                line.moveTo(x, y)
                singleton = Offset(x, y)
                segment = point.segment
            } else {
                line.lineTo(x, y)
                singleton = null
            }
        }
        singleton?.let { drawCircle(color, radius = inset, center = it) }
        drawPath(line, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun RuntimeTrafficPoint.speed(upload: Boolean): Double =
    if (upload) rate.uploadBytesPerSecond else rate.downloadBytesPerSecond

private class TrendRange {
    private var upperBound = 128.0
    private var belowSince: Long? = null

    fun update(peak: Double, now: Long): Double {
        val target = 2.0.pow(ceil(log2((peak * 1.12).coerceAtLeast(128.0))))
        if (target > upperBound) upperBound = target
        if (target < upperBound) {
            val since = belowSince ?: now.also { belowSince = it }
            if (now - since >= 6_000) {
                upperBound = target
                belowSince = null
            }
        } else {
            belowSince = null
        }
        return upperBound
    }
}

private fun Double.toDisplayRate(locale: Locale): Pair<String, String> {
    val (divisor, unit) = when {
        this >= 1_000_000_000 -> 1_000_000_000.0 to "GB/s"
        this >= 1_000_000 -> 1_000_000.0 to "MB/s"
        this >= 1_000 -> 1_000.0 to "KB/s"
        else -> 1.0 to "B/s"
    }
    val format = if (divisor == 1.0) "%.0f" else "%.1f"
    return String.format(locale, format, this / divisor) to unit
}
