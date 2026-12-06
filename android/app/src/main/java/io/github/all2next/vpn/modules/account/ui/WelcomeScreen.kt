package io.github.all2next.vpn.modules.account.ui

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.all2next.vpn.modules.account.ui.components.AuthBrandName
import io.github.all2next.vpn.modules.account.ui.components.AuthButton
import io.github.all2next.vpn.modules.account.ui.components.GoogleSignInButton

@Composable
internal fun WelcomeScreen(
    enabled: Boolean,
    onEmailContinue: () -> Unit,
    onOfflineUse: () -> Unit
) {
    val context = LocalContext.current
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val viewportHeight = maxHeight
        Column(
            modifier = Modifier
                .widthIn(max = 488.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Text(
                text = AuthBrandName,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = 42.sp,
                    lineHeight = 48.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-1).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                WelcomeGrid(Modifier.matchParentSize())
                Text(
                    text = "连接，由你掌控。",
                    modifier = Modifier.fillMaxWidth().padding(top = 52.dp, bottom = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.weight(1.2f))
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AuthButton(
                    text = "使用邮箱继续",
                    onClick = onEmailContinue,
                    enabled = enabled,
                    icon = Icons.Outlined.Email
                )
                GoogleSignInButton(
                    enabled = enabled,
                    onClick = {
                        Toast.makeText(context, "Google 登录暂未开放", Toast.LENGTH_SHORT).show()
                    }
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TextButton(
                        onClick = onOfflineUse,
                        enabled = enabled,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onBackground
                        )
                    ) {
                        Text("仅本地使用", style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(
                        text = "无需账号也可使用本地功能",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeGrid(modifier: Modifier) {
    val lineColor = MaterialTheme.colorScheme.onBackground
    Canvas(modifier) {
        val farWidth = size.width * 0.48f
        val nearWidth = size.width
        val fade = Brush.verticalGradient(
            colors = listOf(lineColor.copy(alpha = 0.12f), lineColor.copy(alpha = 0.05f), Color.Transparent)
        )
        val strokeWidth = 0.75.dp.toPx()
        for (column in -7..7) {
            val x = column / 14f
            drawLine(
                brush = fade,
                start = Offset(center.x + x * farWidth, 0f),
                end = Offset(center.x + x * nearWidth, size.height),
                strokeWidth = strokeWidth
            )
        }
        for (row in 1..9) {
            val progress = row / 9f
            val depth = progress * progress
            val y = size.height * depth
            val halfWidth = (farWidth + (nearWidth - farWidth) * depth) / 2
            drawLine(
                brush = fade,
                start = Offset(center.x - halfWidth, y),
                end = Offset(center.x + halfWidth, y),
                strokeWidth = strokeWidth
            )
        }
    }
}
