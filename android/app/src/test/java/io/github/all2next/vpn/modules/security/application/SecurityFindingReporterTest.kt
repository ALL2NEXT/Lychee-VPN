package io.github.all2next.vpn.modules.security.application

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class SecurityFindingReporterTest {
    @Test
    fun queuesAllowedFindingsAndRetriesAfterTheReporterIsRecreated() {
        val context = RuntimeEnvironment.getApplication()
        val attempts = mutableListOf<List<String>>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val failing = SecurityFindingReporter(scope) { _, codes, _ ->
            attempts += codes
            Result.failure(IllegalStateException("offline"))
        }
        assertFalse(failing.reportFindings(context, arrayOf("screenshot_capture", "frida_integrity_unavailable")))
        assertTrue(failing.reportFindings(context, arrayOf(" build_fixture ", "build_fixture", "")))
        val preferences = context.getSharedPreferences("native_security_reports", Context.MODE_PRIVATE)
        assertEquals(setOf("build_fixture"), preferences.getStringSet("pending_finding_codes", null))

        val reloaded = SecurityFindingReporter(scope) { _, codes, _ ->
            attempts += codes
            Result.success(Unit)
        }
        reloaded.flushPendingFindings(context)
        assertEquals(listOf(listOf("build_fixture"), listOf("build_fixture")), attempts)
        assertFalse(preferences.contains("pending_finding_codes"))
    }
}
