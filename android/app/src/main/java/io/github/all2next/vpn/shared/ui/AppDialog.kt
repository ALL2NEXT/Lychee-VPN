package io.github.all2next.vpn.shared.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val darkPopup: Boolean
    @Composable get() = MaterialTheme.colorScheme.surface.luminance() < 0.5f

private val popupColor: Color
    @Composable get() = if (darkPopup) Color(0xFF2C2C2E) else Color(0xFFFAFAFC)

@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable RowScope.() -> Unit,
    dismissButton: (@Composable RowScope.() -> Unit)? = null,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    contentScrolls: Boolean = false,
    properties: DialogProperties = DialogProperties()
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        val separator = if (darkPopup) Color(0xFF505053) else Color(0xFFD1D1D6)
        Surface(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = popupColor,
            contentColor = if (darkPopup) Color.White else Color(0xFF1C1C1E)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 8.dp)) {
                    ProvideTextStyle(
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                        ), title
                    )
                }
                Box(
                    Modifier.weight(1f, fill = false).padding(horizontal = 18.dp).padding(bottom = 18.dp)
                        .then(if (contentScrolls) Modifier else Modifier.verticalScroll(rememberScrollState())),
                    contentAlignment = Alignment.TopCenter
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                }
                HorizontalDivider(thickness = 0.5.dp, color = separator)
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(separator),
                    horizontalArrangement = Arrangement.spacedBy(0.5.dp)
                ) {
                    dismissButton?.invoke(this)
                    ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)) {
                        confirmButton()
                    }
                }
            }
        }
    }
}

@Composable
fun RowScope.DialogAction(
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable () -> Unit
) {
    val tint = when {
        !enabled -> if (darkPopup) Color(0xFF98989D) else Color(0xFF8E8E93)
        destructive -> if (darkPopup) Color(0xFFFF453A) else Color(0xFFD70015)
        else -> if (darkPopup) Color(0xFF409CFF) else Color(0xFF0066CC)
    }
    Box(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).background(popupColor)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            ProvideTextStyle(
                LocalTextStyle.current.copy(fontSize = 17.sp, lineHeight = 22.sp, textAlign = TextAlign.Center),
                content
            )
        }
    }
}

@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        shape = RoundedCornerShape(16.dp),
        containerColor = popupColor,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
        content = content
    )
}
