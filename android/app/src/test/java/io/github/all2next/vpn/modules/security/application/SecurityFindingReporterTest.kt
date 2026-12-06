package io.github.all2next.vpn.modules.security.application

import android.app.Application
import android.content.Context
import io.github.all2next.vpn.shared.model.BackendSessionRef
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
        val session = BackendSessionRef("https://backend.example", "some-user")
        val key = "pending_findings:https://backend.example|some-user"
        val failing = SecurityFindingReporter(scope, requestSession = { session }) { _, codes, _ ->
            attempts += codes
            Result.failure(IllegalStateException("offline"))
        }
        assertFalse(failing.reportFindings(context, arrayOf("screenshot_capture", "frida_integrity_unavailable")))
        assertTrue(failing.reportFindings(context, arrayOf(" build_fixture ", "build_fixture", "")))
        val preferences = context.getSharedPreferences("native_security_reports", Context.MODE_PRIVATE)
        assertEquals(setOf("build_fixture"), preferences.getStringSet(key, null))

        val reloaded = SecurityFindingReporter(scope, requestSession = { session }) { _, codes, _ ->
            attempts += codes
            Result.success(Unit)
        }
        reloaded.flushPendingFindings(context)
        assertEquals(listOf(listOf("build_fixture"), listOf("build_fixture")), attempts)
        assertFalse(preferences.contains(key))
    }

    @Test
    fun preLoginFindingsWaitForAuthenticationAndFailedReportsStayWithTheirOwner() {
        val context = RuntimeEnvironment.getApplication()
        val first = BackendSessionRef("https://backend.example", "account-a")
        val second = BackendSessionRef("https://backend.example", "account-b")
        var current: BackendSessionRef? = null
        val attempts = mutableListOf<Pair<String, List<String>>>()
        val reporter = SecurityFindingReporter(CoroutineScope(Dispatchers.Unconfined), { current }) { session, codes, _ ->
            attempts += session.uid to codes
            if (session === first) Result.failure(IllegalStateException("offline")) else Result.success(Unit)
        }
        assertTrue(reporter.reportFindings(context, arrayOf("root_uid")))
        assertTrue(attempts.isEmpty())
        current = first
        reporter.flushPendingFindings(context)
        assertEquals(listOf("account-a" to listOf("root_uid")), attempts)
        current = second
        reporter.flushPendingFindings(context)
        assertTrue(reporter.reportFindings(context, arrayOf("root_mount")))
        assertEquals(listOf("account-a" to listOf("root_uid"), "account-b" to listOf("root_mount")), attempts)
    }
}
