package io.github.all2next.vpn.modules.account.ui

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
    message: String?,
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
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Text(
                text = AuthBrandName,
                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
                style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = 42.sp,
                    lineHeight = 48.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-1).sp
                ),
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            WelcomeGrid(Modifier.fillMaxWidth().height(96.dp).clipToBounds())
            Text(
                text = "连接，由你掌控。",
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 8.dp, end = 24.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.weight(1.2f))
            Column(
                modifier = Modifier
                    .widthIn(max = 488.dp)
                    .fillMaxWidth()
                    .padding(start = 24.dp, top = 24.dp, end = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (!message.isNullOrBlank()) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center
                    )
                }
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
        val grid = Path()
        val edgeDrop = 3.dp.toPx()
        for (row in listOf(0, 5, 11, 19, 30, 45, 65, 90)) {
            val y = row.dp.toPx()
            grid.moveTo(0f, y + edgeDrop)
            grid.quadraticTo(center.x, y, size.width, y + edgeDrop)
        }
        val columnSpacing = size.width * (22f / 390f)
        for (column in -20..20) {
            val offset = column * columnSpacing
            grid.moveTo(center.x + offset * 0.55f, 0f)
            grid.lineTo(center.x + offset * 1.9f, size.height)
        }
        val fade = Brush.verticalGradient(
            0f to lineColor.copy(alpha = 0.15f),
            0.5f to lineColor.copy(alpha = 0.065f),
            1f to lineColor.copy(alpha = 0f)
        )
        drawPath(grid, brush = fade, style = Stroke(width = 0.7.dp.toPx()))
    }
}
