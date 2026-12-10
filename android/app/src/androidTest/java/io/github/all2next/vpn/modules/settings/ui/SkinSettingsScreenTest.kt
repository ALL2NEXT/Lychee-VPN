package io.github.all2next.vpn.modules.settings.ui

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.all2next.vpn.modules.home.api.HomeModuleSettings
import io.github.all2next.vpn.shared.model.SkinSettings
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SkinSettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun liquidGlassRefractionSettingMatchesPlatformSupport() {
        compose.setContent {
            MaterialTheme {
                SkinSettingsScreen(
                    skinSettingsFlow = MutableStateFlow(SkinSettings()),
                    homeModuleSettingsFlow = MutableStateFlow(HomeModuleSettings()),
                    onUpdateSkinSettings = {},
                    onHomeModuleSettingsChanged = {},
                    onBack = {}
                )
            }
        }

        val refractionSetting = compose.onNodeWithText("液态玻璃折射")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            refractionSetting.assertExists()
        } else {
            refractionSetting.assertDoesNotExist()
        }
    }
}
