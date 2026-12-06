package io.github.all2next.vpn.modules.account.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

internal val AuthPasswordLength = 8..128

@Composable
internal fun AuthEmailField(
    value: String,
    onValueChange: (String) -> Unit,
    validEmail: Boolean,
    enabled: Boolean
) {
    AuthTextField(
        label = "邮箱地址",
        placeholder = "请输入邮箱地址",
        value = value,
        onValueChange = { onValueChange(it.take(254)) },
        enabled = enabled,
        keyboardType = KeyboardType.Email,
        errorMessage = "邮箱格式无效".takeIf { value.isNotBlank() && !validEmail }
    )
}

@Composable
internal fun AuthPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    label: String = "密码",
    placeholder: String = "请输入密码",
    errorMessage: String? = "密码长度需在 8～128 个字符之间".takeIf {
        value.isNotBlank() && value.length !in AuthPasswordLength
    },
    onDone: (() -> Unit)? = null
) {
    var visible by remember { mutableStateOf(false) }
    AuthTextField(
        label = label,
        placeholder = placeholder,
        value = value,
        onValueChange = { onValueChange(it.take(AuthPasswordLength.last)) },
        enabled = enabled,
        keyboardType = KeyboardType.Password,
        errorMessage = errorMessage,
        onDone = onDone,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }, enabled = enabled) {
                Icon(
                    imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = if (visible) "隐藏$label" else "显示$label"
                )
            }
        }
    )
}

@Composable
internal fun AuthTextField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    errorMessage: String? = null,
    onDone: (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.labelMedium,
            color = colors.onBackground
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics { contentDescription = label },
            placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium) },
            supportingText = errorMessage?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
            trailingIcon = trailingIcon,
            enabled = enabled,
            isError = errorMessage != null,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.onSurface,
                unfocusedBorderColor = colors.outlineVariant,
                disabledBorderColor = colors.outlineVariant.copy(alpha = 0.5f),
                focusedPlaceholderColor = colors.onSurfaceVariant,
                unfocusedPlaceholderColor = colors.onSurfaceVariant,
                cursorColor = colors.onSurface
            ),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done
            ),
            keyboardActions = if (onDone == null) KeyboardActions.Default else KeyboardActions(
                onDone = { onDone() }
            )
        )
    }
}
