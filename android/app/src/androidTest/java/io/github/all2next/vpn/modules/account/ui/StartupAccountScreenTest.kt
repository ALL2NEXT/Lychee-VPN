package io.github.all2next.vpn.modules.account.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.all2next.vpn.shared.model.BackendAppSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupAccountScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun welcomeOffersThreeActionsAndReturningToLoginKeepsOnlyTheEmail() {
        var offlineUses = 0
        compose.setContent {
            StartupAccountScreen(
                backendSettings = BackendAppSettings(),
                isBusy = false,
                message = null,
                onLogin = { _, _ -> },
                onRegister = { _, _, _ -> },
                onOfflineUse = { offlineUses++ }
            )
        }

        compose.onAllNodes(hasClickAction()).assertCountEquals(3)
        compose.onNodeWithText("使用邮箱继续").assertIsDisplayed()
        compose.onNodeWithText("使用 Google 继续").performClick()
        compose.onNodeWithText("仅本地使用").assertIsDisplayed()
        compose.onNodeWithText("创建账号").assertDoesNotExist()

        click("使用邮箱继续")
        enter("邮箱地址", "user@example.com")
        enter("密码", "password123")
        compose.onNodeWithContentDescription("显示密码").performClick()
        compose.onNodeWithContentDescription("隐藏密码").assertExists()
        click("创建账号")
        compose.onNodeWithContentDescription("邮箱地址").assertTextContains("user@example.com")

        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("邮箱地址").assertTextContains("user@example.com")
        compose.onNodeWithText("登录").assertIsNotEnabled()
        compose.onNodeWithContentDescription("显示密码").assertExists()

        compose.onNodeWithContentDescription("返回").performClick()
        click("仅本地使用")
        compose.runOnIdle { assertEquals(1, offlineUses) }
    }

    @Test
    fun registrationUsesCurrentBackendSettingsForAccessAndInvitationCodes() {
        val settings = mutableStateOf(BackendAppSettings(registrationEnabled = false))
        val registrations = mutableListOf<Triple<String, String, String>>()
        compose.setContent {
            StartupAccountScreen(
                backendSettings = settings.value,
                isBusy = false,
                message = null,
                onLogin = { _, _ -> },
                onRegister = { email, password, code -> registrations.add(Triple(email, password, code)) },
                onOfflineUse = {}
            )
        }

        click("使用邮箱继续")
        compose.onNodeWithText("用户注册暂未开放").assertExists()
        compose.onNodeWithText("创建账号").assertDoesNotExist()
        compose.runOnIdle { settings.value = BackendAppSettings(requireAdminRegistrationCode = true) }
        click("创建账号")
        compose.onNodeWithContentDescription("邀请码（必填）").assertExists()
        compose.onNodeWithText("添加邀请码").assertDoesNotExist()
        compose.runOnIdle { settings.value = BackendAppSettings() }
        compose.onNodeWithContentDescription("邀请码（选填）").assertDoesNotExist()
        click("添加邀请码")
        compose.onNodeWithContentDescription("邀请码（选填）").assertExists()

        enter("邮箱地址", "USER@example.com")
        enter("密码", "password123")
        enter("确认密码", "does-not-match")
        compose.onNodeWithText("注册并登录").assertIsNotEnabled()
        enter("确认密码", "password123")
        compose.onNodeWithText("注册并登录").assertIsEnabled()

        compose.runOnIdle { settings.value = BackendAppSettings(requireAdminRegistrationCode = true) }
        compose.onNodeWithText("注册并登录").assertIsNotEnabled()
        enter("邀请码（必填）", "invite-code")
        compose.onNodeWithText("注册并登录").assertIsEnabled()

        compose.runOnIdle { settings.value = settings.value.copy(registrationEnabled = false) }
        compose.onNodeWithContentDescription("邮箱地址").assertIsNotEnabled()
        compose.onNodeWithText("注册并登录").assertIsNotEnabled()
        compose.runOnIdle { settings.value = settings.value.copy(registrationEnabled = true) }
        click("注册并登录")
        compose.runOnIdle {
            assertEquals(listOf(Triple("user@example.com", "password123", "invite-code")), registrations)
        }
    }

    @Test
    fun loginValidatesInputDisablesSubmissionWhileBusyAndDisplaysServerErrors() {
        val busy = mutableStateOf(false)
        val message = mutableStateOf<String?>(null)
        val logins = mutableListOf<Pair<String, String>>()
        compose.setContent {
            StartupAccountScreen(
                backendSettings = BackendAppSettings(),
                isBusy = busy.value,
                message = message.value,
                onLogin = { email, password ->
                    logins.add(email to password)
                    busy.value = true
                },
                onRegister = { _, _, _ -> },
                onOfflineUse = {}
            )
        }

        click("使用邮箱继续")
        enter("邮箱地址", "invalid")
        enter("密码", "password123")
        compose.onNodeWithText("登录").assertIsNotEnabled()
        enter("邮箱地址", " User@example.com ")
        enter("密码", "short")
        compose.onNodeWithText("登录").assertIsNotEnabled()
        enter("密码", "password123")
        click("登录")
        compose.onNodeWithText("正在登录…").assertIsNotEnabled()
        compose.onNodeWithContentDescription("返回").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(listOf("user@example.com" to "password123"), logins)
            message.value = "邮箱或密码错误"
            busy.value = false
        }
        compose.onNodeWithText("邮箱或密码错误").assertExists()
        click("创建账号")
        compose.onNodeWithText("邮箱或密码错误").assertDoesNotExist()
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun enter(label: String, text: String) {
        compose.onNodeWithContentDescription(label).performScrollTo().performTextReplacement(text)
    }
}
