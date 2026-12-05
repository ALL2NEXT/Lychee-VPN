package io.github.all2next.vpn.core.platform.configuration

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class AppConfigMigrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun clearPreferences() {
        context.getSharedPreferences("lychee_app_config", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("chimera_app_config", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun customBackendAddressMigratesWithoutChangingItsValue() {
        clearPreferences()
        val customUrl = "https://my-backend.example/api-root"
        context.getSharedPreferences("chimera_app_config", Context.MODE_PRIVATE)
            .edit().putString("backend_url", customUrl).commit()

        AppConfig.initialize(context)

        assertEquals(customUrl, AppConfig.BACKEND_URL)
        assertEquals(
            customUrl,
            context.getSharedPreferences("lychee_app_config", Context.MODE_PRIVATE)
                .getString("backend_url", null)
        )
        assertEquals(
            customUrl,
            context.getSharedPreferences("chimera_app_config", Context.MODE_PRIVATE)
                .getString("backend_url", null)
        )
        assertTrue(AppConfig.updateBackendUrl(context, "https://updated.example"))
        assertEquals("https://updated.example", AppConfig.BACKEND_URL)
        AppConfig.resetBackendUrl(context)
        AppConfig.initialize(context)
        assertEquals(AppConfig.DEFAULT_BACKEND_URL, AppConfig.BACKEND_URL)
    }

    @Test
    fun historicalDefaultAddressMovesToTheCurrentConfiguredDefault() {
        clearPreferences()
        context.getSharedPreferences("chimera_app_config", Context.MODE_PRIVATE)
            .edit().putString("backend_url", "https://chimera.11145149.xyz").commit()

        AppConfig.initialize(context)

        assertEquals(AppConfig.DEFAULT_BACKEND_URL, AppConfig.BACKEND_URL)
        assertEquals(
            AppConfig.DEFAULT_BACKEND_URL,
            context.getSharedPreferences("lychee_app_config", Context.MODE_PRIVATE)
                .getString("backend_url", null)
        )
    }
}
