package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.account.api.AccountInfo
import io.github.all2next.vpn.modules.account.api.AccountSession
import io.github.all2next.vpn.modules.account.api.AccountSessionDevice
import io.github.all2next.vpn.modules.account.application.accountSecurityMessage
import io.github.all2next.vpn.shared.ui.AppAlertDialog
import io.github.all2next.vpn.shared.ui.components.SettingsListRow
import io.github.all2next.vpn.shared.ui.components.SettingsListSectionHeader
import kotlinx.coroutines.launch

private enum class SecurityPanel { DEVICES, PASSWORD, EMAIL, LOGOUT_ALL }

@Composable
internal fun AccountSecurityContent(account: AccountInfo, session: AccountSession) {
    val scope = rememberCoroutineScope()
    var panel by remember(account.uid) { mutableStateOf<SecurityPanel?>(null) }
    var devices by remember(account.uid) { mutableStateOf<List<AccountSessionDevice>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var entered by remember(panel) { mutableStateOf("") }
    var replacement by remember(panel) { mutableStateOf("") }
    var confirm by remember(panel) { mutableStateOf("") }

    fun action(onSuccess: () -> Unit = {}, operation: suspend () -> Result<*>) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                operation().fold({ onSuccess() }, { message = accountSecurityMessage(it) })
            } finally {
                busy = false
            }
        }
    }

    Column {
        SettingsListSectionHeader("账户安全")
        SettingsListRow(Icons.Outlined.PhoneAndroid, "登录设备", subtitle = "查看和撤销登录会话", onClick = {
            panel = SecurityPanel.DEVICES
            devices = emptyList()
            action { session.loginDevices().onSuccess { devices = it } }
        })
        SettingsListRow(Icons.Outlined.Lock, "修改密码", subtitle = "修改后需重新登录",
            onClick = { message = null; panel = SecurityPanel.PASSWORD })
        SettingsListRow(Icons.Outlined.VerifiedUser, "邮箱所有权",
            subtitle = if (account.emailVerified) "已验证" else "验证后可通过邮箱重置密码",
            onClick = if (account.emailVerified) null else ({ message = null; panel = SecurityPanel.EMAIL }))
    }

    val currentPanel = panel ?: return
    AppAlertDialog(
        onDismissRequest = { if (!busy) panel = null },
        title = { Text(when (currentPanel) {
            SecurityPanel.DEVICES -> "登录设备"
            SecurityPanel.PASSWORD -> "修改密码"
            SecurityPanel.EMAIL -> "验证邮箱"
            SecurityPanel.LOGOUT_ALL -> "退出所有设备"
        }) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 370.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (busy) Text("处理中…")
                message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                when (currentPanel) {
                    SecurityPanel.DEVICES -> {
                        if (devices.isEmpty() && !busy && message == null) Text("暂无有效会话")
                        devices.forEach { device ->
                            val name = listOf(device.brand, device.model).filter(String::isNotBlank).joinToString(" ")
                            Text((name.ifBlank { "未知设备" }) + if (device.current) "（本机）" else "",
                                style = MaterialTheme.typography.titleSmall)
                            Text("登录 ${localSessionTime(device.createdAt)}")
                            Text("最近活动 ${localSessionTime(device.lastUsedAt)}")
                            Text("会话到期 ${localSessionTime(device.absoluteExpiresAt)}")
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    action(onSuccess = {
                                        if (device.current) panel = null else devices = devices.filter { it.id != device.id }
                                    }) {
                                        if (device.current) session.logout(false) else session.revokeDeviceSession(device.id)
                                    }
                                }
                            ) { Text(if (device.current) "退出本机" else "撤销登录") }
                        }
                        TextButton(enabled = !busy, onClick = { panel = SecurityPanel.LOGOUT_ALL; message = null }) {
                            Text("退出所有设备")
                        }
                    }
                    SecurityPanel.PASSWORD -> {
                        Text("修改后，所有设备需要用新密码重新登录。")
                        SecurityPasswordField("当前密码", entered, { entered = it }, !busy)
                        SecurityPasswordField("新密码（15～128 个字符）", replacement, { replacement = it }, !busy)
                        SecurityPasswordField("确认新密码", confirm, { confirm = it }, !busy)
                    }
                    SecurityPanel.EMAIL -> {
                        Text(account.email)
                        TextButton(enabled = !busy, onClick = {
                            action(onSuccess = { message = "验证码将发送到该邮箱" }) { session.sendVerificationCode() }
                        }) { Text("发送验证码") }
                        OutlinedTextField(
                            value = entered,
                            onValueChange = { input -> entered = input.filter { it in '0'..'9' }.take(8) },
                            label = { Text("邮箱验证码") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            enabled = !busy
                        )
                    }
                    SecurityPanel.LOGOUT_ALL -> Text("所有设备上的当前登录会话都将失效。")
                }
            }
        },
        dismissButton = if (currentPanel == SecurityPanel.DEVICES) null else ({
            TextButton(enabled = !busy, onClick = { panel = null }) { Text("取消") }
        }),
        confirmButton = {
            val enabled = !busy && when (currentPanel) {
                SecurityPanel.PASSWORD -> entered.isNotBlank() && replacement.codePointCount(0, replacement.length) in 15..128 &&
                    replacement == confirm
                SecurityPanel.EMAIL -> entered.length == 8
                else -> true
            }
            TextButton(enabled = enabled, onClick = {
                when (currentPanel) {
                    SecurityPanel.DEVICES -> panel = null
                    SecurityPanel.PASSWORD -> action(onSuccess = { panel = null }) { session.changePassword(entered, replacement) }
                    SecurityPanel.EMAIL -> action(onSuccess = { panel = null }) { session.verifyEmail(entered) }
                    SecurityPanel.LOGOUT_ALL -> action(onSuccess = { panel = null }) { session.logout(true) }
                }
            }) { Text(if (currentPanel == SecurityPanel.DEVICES) "关闭" else "确认") }
        }
    )
}

@Composable
private fun SecurityPasswordField(label: String, value: String, change: (String) -> Unit, enabled: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = { change(it.take(256)) },
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        enabled = enabled
    )
}

private fun localSessionTime(value: String): String = runCatching {
    java.time.Instant.parse(value).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}.getOrDefault(value)
