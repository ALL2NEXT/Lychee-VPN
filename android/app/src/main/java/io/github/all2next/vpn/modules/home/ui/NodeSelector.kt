package io.github.all2next.vpn.modules.home.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ProxyModeToggle(isGlobalMode: Boolean, onModeChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = colors.surface.copy(alpha = 0.48f)) {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(3.dp)) {
            listOf(false, true).forEach { global ->
                val selected = global == isGlobalMode
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                    color = if (selected) colors.surface else androidx.compose.ui.graphics.Color.Transparent
                ) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 30.dp)
                            .selectable(selected, role = Role.RadioButton) { onModeChange(global) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (global) "全局" else "智能", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
