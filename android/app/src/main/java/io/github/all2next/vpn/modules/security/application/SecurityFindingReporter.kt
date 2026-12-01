package io.github.all2next.vpn.modules.security.application

import android.content.Context
import android.util.Log
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.platform.security.SecurityFindingSink
import io.github.all2next.vpn.modules.security.data.sendSecurityFindings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SecurityFindingReporter(
    private val reportScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val sendReport: suspend (Context, List<String>, Long) -> Result<Unit> = ::sendSecurityFindings
) : SecurityFindingSink {
    private val reportMutex = Mutex()
    private val reportedCodes = linkedSetOf<String>()

    @Synchronized
    override fun reportFindings(context: Context, codes: Array<String>): Boolean {
        if (!BuildConfig.SECURITY_REPORT_FINDINGS) return false
        val findings = normalizeFindings(codes).filter(::isReportable)
        if (findings.isEmpty()) return false

        val appContext = context.applicationContext
        val newFindings = findings.filterNot(reportedCodes::contains)
        if (newFindings.isEmpty()) {
            flushPendingFindings(appContext)
            return true
        }
        val saved = enqueueFindings(appContext, newFindings)
        if (saved) reportedCodes.addAll(newFindings)
        if (saved) flushPendingFindings(appContext)
        return saved
    }

    private fun normalizeFindings(codes: Array<String>): List<String> = codes.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { it.take(160) }
        .distinct()
        .take(MAX_PENDING_CODES)
        .toList()

    private fun enqueueFindings(context: Context, findings: List<String>): Boolean = synchronized(this) {
        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val pending = preferences.getStringSet(PENDING_CODES_KEY, emptySet()).orEmpty().toMutableSet()
        val retained = pending.filterNot(findings::contains)
            .take((MAX_PENDING_CODES - findings.size).coerceAtLeast(0))
        val bounded = (retained + findings).toSet()
        preferences.edit()
            .putStringSet(PENDING_CODES_KEY, bounded)
            .commit()
    }

    private fun isReportable(code: String): Boolean =
        code != "screenshot_capture" && code != "frida_integrity_unavailable"

    override fun flushPendingFindings(context: Context) {
        if (!BuildConfig.SECURITY_REPORT_FINDINGS) return
        val appContext = context.applicationContext
        reportScope.launch {
            flushPendingFindingsNow(appContext, BACKGROUND_REPORT_TIMEOUT_MS)
        }
    }

    private suspend fun flushPendingFindingsNow(
        appContext: Context,
        timeoutMs: Long,
        prioritizedCodes: Set<String> = emptySet()
    ): Boolean = reportMutex.withLock {
        val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        while (true) {
            val pending = synchronized(this@SecurityFindingReporter) {
                val stored = preferences.getStringSet(PENDING_CODES_KEY, emptySet()).orEmpty()
                val allowed = stored.filterTo(linkedSetOf(), ::isReportable)
                if (allowed != stored) {
                    val editor = preferences.edit()
                    if (allowed.isEmpty()) editor.remove(PENDING_CODES_KEY)
                    else editor.putStringSet(PENDING_CODES_KEY, allowed)
                    editor.commit()
                }
                val ordered = (prioritizedCodes.filter { it in allowed } +
                    allowed.filterNot { it in prioritizedCodes }).take(20)
                ordered
            }
            if (pending.isEmpty()) return@withLock true
            val result = sendReport(appContext, pending, timeoutMs)
            if (result.isFailure) {
                Log.w(TAG, "Could not upload security findings; will retry later", result.exceptionOrNull())
                return@withLock false
            }
            val removed = synchronized(this@SecurityFindingReporter) {
                val latest = preferences.getStringSet(PENDING_CODES_KEY, emptySet())
                    .orEmpty().toMutableSet()
                latest.removeAll(pending)
                val editor = preferences.edit()
                if (latest.isEmpty()) editor.remove(PENDING_CODES_KEY)
                else editor.putStringSet(PENDING_CODES_KEY, latest)
                editor.commit()
            }
            if (!removed) return@withLock false
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }
    private companion object {
        const val TAG = "NativeSecurity"
        const val PREFERENCES_NAME = "native_security_reports"
        const val PENDING_CODES_KEY = "pending_finding_codes"
        const val MAX_PENDING_CODES = 64
        const val BACKGROUND_REPORT_TIMEOUT_MS = 10_000L
    }
}
