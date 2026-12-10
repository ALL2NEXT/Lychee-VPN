package io.github.all2next.vpn.modules.settings.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    fun liquidGlassSettingIsAvailableOnEverySupportedAndroidVersion() {
        var updatedSettings: SkinSettings? = null
        compose.setContent {
            MaterialTheme {
                SkinSettingsScreen(
                    skinSettingsFlow = MutableStateFlow(SkinSettings()),
                    homeModuleSettingsFlow = MutableStateFlow(HomeModuleSettings()),
                    onUpdateSkinSettings = { update ->
                        updatedSettings = update(SkinSettings())
                    },
                    onHomeModuleSettingsChanged = {},
                    onBack = {}
                )
            }
        }

        compose.onNodeWithText("液态玻璃效果").assertExists().performClick()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(true, updatedSettings?.liquidGlassEnabled)
        }
    }
}
