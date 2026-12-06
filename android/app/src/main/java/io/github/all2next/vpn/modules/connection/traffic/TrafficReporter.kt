package io.github.all2next.vpn.modules.connection.traffic

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.all2next.vpn.modules.account.api.AccountAccess
import io.github.all2next.vpn.modules.account.api.readAccountIdentity
import io.github.all2next.vpn.shared.model.BackendSessionRef

/** Uploads persisted traffic without tying the request lifecycle to the VPN service. */
object TrafficReporter {
    private const val TAG = "TrafficReporter"
    private const val REPORT_TIMEOUT_MS = 8_000L

    private val reportingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val reportMutex = Mutex()

    fun reportPendingAsync(context: Context, reason: String) {
        val appContext = context.applicationContext
        val account = readAccountIdentity(appContext)
        val session = account.requestSession() ?: return
        if (account.isOfflineMode()) return
        reportingScope.launch {
            try {
                reportPending(appContext, account, session)
            } catch (error: Exception) {
                Log.w(TAG, "Traffic report attempt failed: reason=$reason", error)
            }
        }
    }

    private suspend fun reportPending(context: Context, account: AccountAccess, session: BackendSessionRef) = reportMutex.withLock {
        if (session !== account.requestSession() || account.isOfflineMode()) return
        val records = LocalTrafficUsageStore.pending(context).filter {
            it.accountUid == session.uid && it.backendUrl == session.backendUrl
        }
        if (records.isEmpty()) return

        processPendingTrafficRecords(
            records = records,
            report = { record ->
                val result = reportTraffic(
                    session = session,
                    // Namespace daily records while keeping the backend idempotency key stable.
                    sessionId = "daily-${record.id}",
                    subscriptionGroupName = "",
                    startedAt = LocalTrafficUsageStore.dayStartMillis(record.day),
                    endedAt = record.endedAt,
                    uploadBytes = record.uploadBytes,
                    downloadBytes = record.downloadBytes,
                    timeoutMs = REPORT_TIMEOUT_MS,
                )
                if (result.isFailure) {
                    Log.w(
                        TAG,
                        "Traffic report retained for next connection: day=${record.day}",
                        result.exceptionOrNull(),
                    )
                }
                result.isSuccess
            },
            acknowledge = { record ->
                LocalTrafficUsageStore.acknowledge(
                    context = context,
                    recordId = record.id,
                    uploadedUploadBytes = record.uploadBytes,
                    uploadedDownloadBytes = record.downloadBytes,
                )
                Log.i(TAG, "Traffic report acknowledged: day=${record.day}")
            },
        )
    }
}

internal suspend fun processPendingTrafficRecords(
    records: List<PendingDailyTrafficRecord>,
    report: suspend (PendingDailyTrafficRecord) -> Boolean,
    acknowledge: (PendingDailyTrafficRecord) -> Unit,
) {
    records.forEach { record ->
        if (report(record)) acknowledge(record)
    }
}
