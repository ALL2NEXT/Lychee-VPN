package io.github.all2next.vpn.modules.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.drawable.toBitmap
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.R
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader

@Composable
internal fun AboutSettingsContent(
    githubUrl: String,
    websiteUrl: String,
    feedbackEmail: String,
    feedbackUrl: String,
    telegramUrl: String,
    appIconResourceId: Int,
    onOpenBackendDialog: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val appIcon = remember(appIconResourceId, configuration) {
        val drawable = resources.getDrawable(appIconResourceId, context.theme)
            ?: context.packageManager.getApplicationIcon(context.packageName)
        drawable.toBitmap(
            width = drawable.intrinsicWidth.coerceAtLeast(1),
            height = drawable.intrinsicHeight.coerceAtLeast(1)
        ).asImageBitmap()
    }
    val hasFeedbackAction = feedbackEmail.isNotBlank() || feedbackUrl.isNotBlank()
    var iconClickCount by remember { mutableIntStateOf(0) }
    var lastIconClickAt by remember { mutableLongStateOf(0L) }

    fun handleAppNameClick() {
        val now = SystemClock.elapsedRealtime()
        iconClickCount = if (lastIconClickAt > 0L && now - lastIconClickAt <= 1_500L) {
            iconClickCount + 1
        } else {
            1
        }
        lastIconClickAt = now
        if (iconClickCount >= 5) {
            iconClickCount = 0
            onOpenBackendDialog()
        }
    }

    fun openLink(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    Column {
        SettingsListSectionHeader("应用信息")
        SettingsListRow(
            title = stringResource(R.string.app_name),
            subtitle = "版本 ${BuildConfig.VERSION_NAME}",
            modifier = Modifier.clickable(onClick = ::handleAppNameClick),
            leadingContent = {
                Image(bitmap = appIcon, contentDescription = null)
            }
        )
        if (websiteUrl.isNotBlank() || hasFeedbackAction || githubUrl.isNotBlank() || telegramUrl.isNotBlank()) {
            SettingsListSectionHeader("链接与反馈")
        }
        if (websiteUrl.isNotBlank()) {
            SettingsListRow(
                icon = Icons.Outlined.Language,
                title = "官网",
                subtitle = websiteUrl,
                onClick = { openLink(websiteUrl) }
            )
        }
        if (hasFeedbackAction) {
            SettingsListRow(
                icon = Icons.Outlined.Email,
                title = "反馈",
                subtitle = feedbackEmail.ifBlank { feedbackUrl },
                onClick = {
                    if (feedbackEmail.isNotBlank()) {
                        context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                            clipboard.setPrimaryClip(ClipData.newPlainText("email", feedbackEmail))
                            Toast.makeText(context, "邮箱已复制", Toast.LENGTH_SHORT).show()
                        }
                    }
                    if (feedbackUrl.isNotBlank()) {
                        openLink(feedbackUrl)
                    }
                }
            )
        }
        if (githubUrl.isNotBlank()) {
            SettingsListRow(
                title = "GitHub",
                subtitle = githubUrl,
                onClick = { openLink(githubUrl) },
                leadingContent = {
                    Icon(
                        painter = painterResource(R.drawable.ic_github),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
        }
        if (telegramUrl.isNotBlank()) {
            SettingsListRow(
                title = "Telegram",
                subtitle = telegramUrl,
                onClick = { openLink(telegramUrl) },
                leadingContent = {
                    Icon(
                        painter = painterResource(R.drawable.ic_telegram),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
        }
    }
}
