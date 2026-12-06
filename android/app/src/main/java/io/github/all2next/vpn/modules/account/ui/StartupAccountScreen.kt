package io.github.all2next.vpn.modules.account.ui

import android.util.Patterns
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.all2next.vpn.shared.model.BackendAppSettings
import io.github.all2next.vpn.modules.account.api.AccountLoginChallenge

private enum class StartupPage { Welcome, Login, Register, DeviceLimit }

@Composable
fun StartupAccountScreen(
    backendSettings: BackendAppSettings,
    isBusy: Boolean,
    message: String?,
    onLogin: (email: String, password: String) -> Unit,
    onRegister: (email: String, password: String, registrationCode: String) -> Unit,
    onOfflineUse: () -> Unit,
    loginChallenge: AccountLoginChallenge? = null,
    onCompleteLoginDeviceSelection: (challengeToken: String, selectedDeviceRowIds: List<Long>) -> Unit = { _, _ -> },
    onCancelLoginDeviceChallenge: () -> Unit = {}
) {
    var page by rememberSaveable { mutableStateOf(StartupPage.Welcome) }
    var email by remember { mutableStateOf("") }
    var showMessage by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val normalizedEmail = email.trim().lowercase()
    val validEmail = Patterns.EMAIL_ADDRESS.matcher(normalizedEmail).matches()

    LaunchedEffect(loginChallenge) {
        if (loginChallenge != null) page = StartupPage.DeviceLimit
        else if (page == StartupPage.DeviceLimit) page = StartupPage.Login
    }

    fun dismissKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun navigateTo(destination: StartupPage) {
        if (isBusy || page == destination) return
        if (destination == StartupPage.Register && !backendSettings.registrationEnabled) return
        dismissKeyboard()
        showMessage = false
        page = destination
    }

    BackHandler {
        when (page) {
            StartupPage.Welcome -> Unit
            StartupPage.Login -> navigateTo(StartupPage.Welcome)
            StartupPage.Register -> navigateTo(StartupPage.Login)
            StartupPage.DeviceLimit -> {
                onCancelLoginDeviceChallenge()
                navigateTo(StartupPage.Login)
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    val darkTheme = isSystemInDarkTheme()
    val authColors = remember(colors, darkTheme) {
        val whiteBackground = colors.background == Color.White
        colors.copy(
            primary = if (darkTheme) colors.inverseSurface else Color(0xFF151515),
            onPrimary = if (darkTheme) colors.inverseOnSurface else Color.White,
            onSurfaceVariant = if (whiteBackground) Color(0xFF777777) else colors.onSurfaceVariant,
            outlineVariant = if (whiteBackground) Color(0xFFDEDEDE) else colors.outlineVariant
        )
    }
    MaterialTheme(colorScheme = authColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AnimatedContent(
                targetState = page,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .clipToBounds(),
                transitionSpec = {
                    val direction = if (targetState > initialState) 1 else -1
                    val enter = fadeIn(tween(220)) + slideInHorizontally(tween(220)) {
                        direction * it / 12
                    }
                    val exit = fadeOut(tween(220)) + slideOutHorizontally(tween(220)) {
                        -direction * it / 12
                    }
                    enter togetherWith exit
                },
                label = "Startup account page"
            ) { visiblePage ->
                val isCurrentPage = visiblePage == page
                val enabled = isCurrentPage && !isBusy
                val pageMessage = message.takeIf { enabled && showMessage }
                when (visiblePage) {
                    StartupPage.Welcome -> WelcomeScreen(
                        enabled = enabled,
                        message = message.takeIf { enabled },
                        onEmailContinue = { navigateTo(StartupPage.Login) },
                        onOfflineUse = { if (page == StartupPage.Welcome && !isBusy) onOfflineUse() }
                    )
                    StartupPage.Login -> LoginScreen(
                        email = email,
                        onEmailChange = { email = it },
                        validEmail = validEmail,
                        registrationEnabled = backendSettings.registrationEnabled,
                        enabled = enabled,
                        isBusy = isCurrentPage && isBusy,
                        message = pageMessage,
                        onBack = { navigateTo(StartupPage.Welcome) },
                        onCreateAccount = { navigateTo(StartupPage.Register) },
                        onLogin = { password ->
                            if (page == StartupPage.Login && !isBusy) {
                                dismissKeyboard()
                                showMessage = true
                                onLogin(normalizedEmail, password)
                            }
                        }
                    )
                    StartupPage.Register -> RegisterScreen(
                        email = email,
                        onEmailChange = { email = it },
                        validEmail = validEmail,
                        registrationEnabled = backendSettings.registrationEnabled,
                        requireAdminRegistrationCode = backendSettings.requireAdminRegistrationCode,
                        enabled = enabled,
                        isBusy = isCurrentPage && isBusy,
                        message = pageMessage,
                        onBack = { navigateTo(StartupPage.Login) },
                        onRegister = { password, registrationCode ->
                            if (page == StartupPage.Register && !isBusy && backendSettings.registrationEnabled) {
                                dismissKeyboard()
                                showMessage = true
                                onRegister(normalizedEmail, password, registrationCode)
                            }
                        }
                    )
                    StartupPage.DeviceLimit -> loginChallenge?.let { challenge ->
                        LoginDeviceSelectionScreen(
                            challenge = challenge,
                            isBusy = isCurrentPage && isBusy,
                            onConfirm = { ids ->
                                if (page == StartupPage.DeviceLimit && !isBusy) {
                                    showMessage = true
                                    onCompleteLoginDeviceSelection(challenge.challengeToken, ids)
                                }
                            },
                            onCancel = {
                                onCancelLoginDeviceChallenge()
                                navigateTo(StartupPage.Login)
                            }
                        )
                    } ?: WelcomeScreen(
                        enabled = enabled,
                        message = pageMessage,
                        onEmailContinue = { navigateTo(StartupPage.Login) },
                        onOfflineUse = { if (page == StartupPage.Welcome && !isBusy) onOfflineUse() }
                    )
                }
            }
        }
    }
}
