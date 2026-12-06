package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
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
        onBack = onBack,
        fields = {
            if (!registrationEnabled) {
                Text(
                    text = "用户注册暂未开放，请使用已有账号登录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AuthEmailField(email, onEmailChange, validEmail, canEdit)
            AuthPasswordField(
                placeholder = "8–128 个字符",
                value = password,
                onValueChange = { password = it },
                enabled = canEdit
            )
            AuthPasswordField(
                label = "确认密码",
                placeholder = "请再次输入密码",
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                enabled = canEdit,
                errorMessage = "两次输入的密码不一致".takeIf {
                    confirmPassword.isNotEmpty() && password != confirmPassword
                },
                onDone = submit.takeUnless { showRegistrationCode }
            )
            if (!requireAdminRegistrationCode) {
                OptionalRegistrationCodeButton(
                    expanded = optionalCodeExpanded,
                    enabled = canEdit,
                    onClick = { optionalCodeExpanded = !optionalCodeExpanded }
                )
            }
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
            }
            message?.let { AuthServerMessage(it) }
        },
        actions = {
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
    )
}

@Composable
private fun OptionalRegistrationCodeButton(expanded: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = colors.onBackground)
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        val optionalStyle = SpanStyle(
            color = if (enabled) colors.onSurfaceVariant else LocalContentColor.current,
            fontSize = MaterialTheme.typography.bodySmall.fontSize
        )
        Text(
            text = buildAnnotatedString {
                append("添加邀请码")
                withStyle(optionalStyle) { append("（选填）") }
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
    }
}
