package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.all2next.vpn.modules.account.ui.components.AuthBrandName
import io.github.all2next.vpn.modules.account.ui.components.AuthButton
import io.github.all2next.vpn.modules.account.ui.components.AuthEmailField
import io.github.all2next.vpn.modules.account.ui.components.AuthForm
import io.github.all2next.vpn.modules.account.ui.components.AuthFormFooter
import io.github.all2next.vpn.modules.account.ui.components.AuthPasswordField
import io.github.all2next.vpn.modules.account.ui.components.AuthPasswordLength
import io.github.all2next.vpn.modules.account.ui.components.AuthServerMessage
import io.github.all2next.vpn.modules.account.ui.components.AuthTextField

@Composable
internal fun RegisterScreen(
    email: String,
    onEmailChange: (String) -> Unit,
    validEmail: Boolean,
    registrationEnabled: Boolean,
    requireAdminRegistrationCode: Boolean,
    enabled: Boolean,
    isBusy: Boolean,
    message: String?,
    onBack: () -> Unit,
    onRegister: (password: String, registrationCode: String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var registrationCode by remember { mutableStateOf("") }
    var optionalCodeExpanded by remember { mutableStateOf(false) }
    val showRegistrationCode = requireAdminRegistrationCode || optionalCodeExpanded
    val canEdit = enabled && registrationEnabled
    val canSubmit = canEdit && validEmail && password.length in AuthPasswordLength &&
        password == confirmPassword && (!requireAdminRegistrationCode || registrationCode.isNotBlank())
    val submit = { if (canSubmit) onRegister(password, registrationCode) }

    AuthForm(
        title = "创建账号",
        subtitle = "使用邮箱注册 $AuthBrandName",
        backEnabled = enabled,
        onBack = onBack
    ) {
        if (!registrationEnabled) {
            Text(
                text = "用户注册暂未开放，请使用已有账号登录。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AuthEmailField(email, onEmailChange, validEmail, canEdit)
        AuthPasswordField(
            value = password,
            onValueChange = { password = it },
            enabled = canEdit
        )
        AuthPasswordField(
            label = "确认密码",
            placeholder = "请输入确认密码",
            value = confirmPassword,
            onValueChange = { confirmPassword = it },
            enabled = canEdit,
            errorMessage = "两次输入的密码不一致".takeIf {
                confirmPassword.isNotEmpty() && password != confirmPassword
            },
            onDone = submit.takeUnless { showRegistrationCode }
        )
        if (showRegistrationCode) {
            AuthTextField(
                label = if (requireAdminRegistrationCode) "邀请码（必填）" else "邀请码（选填）",
                placeholder = "请输入邀请码",
                value = registrationCode,
                onValueChange = {
                    registrationCode = it.take(32)
                    optionalCodeExpanded = true
                },
                enabled = canEdit,
                onDone = submit
            )
        } else {
            TextButton(
                onClick = { optionalCodeExpanded = true },
                enabled = canEdit,
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onBackground
                )
            ) {
                Text("添加邀请码", style = MaterialTheme.typography.bodyMedium)
            }
        }
        message?.let { AuthServerMessage(it) }
        AuthButton(
            text = if (isBusy) "正在注册…" else "注册并登录",
            onClick = submit,
            enabled = canSubmit,
            isBusy = isBusy
        )
        AuthFormFooter(
            prompt = "已有账号？",
            action = "立即登录",
            enabled = enabled,
            onClick = onBack
        )
    }
}
