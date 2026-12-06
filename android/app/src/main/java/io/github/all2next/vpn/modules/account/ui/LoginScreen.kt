package io.github.all2next.vpn.modules.account.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import io.github.all2next.vpn.modules.account.ui.components.AuthBrandName
import io.github.all2next.vpn.modules.account.ui.components.AuthButton
import io.github.all2next.vpn.modules.account.ui.components.AuthEmailField
import io.github.all2next.vpn.modules.account.ui.components.AuthForm
import io.github.all2next.vpn.modules.account.ui.components.AuthFormFooter
import io.github.all2next.vpn.modules.account.ui.components.AuthPasswordField
import io.github.all2next.vpn.modules.account.ui.components.AuthPasswordLength
import io.github.all2next.vpn.modules.account.ui.components.AuthServerMessage

@Composable
internal fun LoginScreen(
    email: String,
    onEmailChange: (String) -> Unit,
    validEmail: Boolean,
    registrationEnabled: Boolean,
    enabled: Boolean,
    isBusy: Boolean,
    message: String?,
    onBack: () -> Unit,
    onCreateAccount: () -> Unit,
    onLogin: (password: String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    val canSubmit = enabled && validEmail && password.length in AuthPasswordLength
    val submit = { if (canSubmit) onLogin(password) }

    AuthForm(
        title = "欢迎回来",
        subtitle = "登录你的 $AuthBrandName 账号",
        backEnabled = enabled,
        onBack = onBack,
        fields = {
            AuthEmailField(email, onEmailChange, validEmail, enabled)
            AuthPasswordField(
                value = password,
                onValueChange = { password = it },
                enabled = enabled,
                onDone = submit
            )
            message?.let { AuthServerMessage(it) }
        },
        actions = {
            AuthButton(
                text = if (isBusy) "正在登录…" else "登录",
                onClick = submit,
                enabled = canSubmit,
                isBusy = isBusy
            )
            if (registrationEnabled) {
                AuthFormFooter(
                    prompt = "还没有账号？",
                    action = "创建账号",
                    enabled = enabled,
                    onClick = onCreateAccount
                )
            } else {
                Text(
                    text = "用户注册暂未开放",
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    )
}
