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
import androidx.compose.ui.res.stringResource
import io.github.all2next.vpn.shared.model.ProxyMode
import io.github.all2next.vpn.R

@Composable
internal fun ProxyModeToggle(mode: ProxyMode, onModeChange: (ProxyMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = colors.surface.copy(alpha = 0.48f)) {
        Row(Modifier.fillMaxWidth().selectableGroup().padding(3.dp)) {
            ProxyMode.entries.forEach { option ->
                val selected = option == mode
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                    color = if (selected) colors.surface else androidx.compose.ui.graphics.Color.Transparent
                ) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 30.dp)
                            .selectable(selected, role = Role.RadioButton) { onModeChange(option) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(when (option) {
                            ProxyMode.DIRECT -> R.string.mode_direct
                            ProxyMode.RULE -> R.string.mode_rule
                            ProxyMode.GLOBAL -> R.string.mode_global
                        }), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
