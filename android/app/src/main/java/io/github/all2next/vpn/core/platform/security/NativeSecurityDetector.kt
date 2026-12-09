package io.github.all2next.vpn.core.platform.security

import android.content.Context
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.Proxy
import android.util.Log
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.platform.security.NativeSecurityActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SecurityFinding(val code: String)

/** Full environment scans run only before official source requests; transport safeguards remain live. */
@Keep
object NativeSecurityDetector {
    private const val TAG = "NativeSecurity"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nativeLock = Any()
    private val stateLock = Any()
    @Volatile private var appContext: Context? = null
    @Volatile private var scanCodes: Set<String> = emptySet()
    private val eventCodes = linkedSetOf<String>()
    private val captureCodes = setOf(
        "http_proxy_configured", "http_proxy_pac_configured", "capture_detection_unavailable"
    )
    private val proxyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Proxy.PROXY_CHANGE_ACTION) refreshCapturePolicy(context)
        }
    }

    private val nativeLibraryLoaded = runCatching {
        System.loadLibrary("native-lib")
    }.onFailure { error ->
        Log.e(TAG, "Could not load native security library", error)
    }.isSuccess

    private val mutableFindings = MutableStateFlow<List<SecurityFinding>>(emptyList())
    val findings: StateFlow<List<SecurityFinding>> = mutableFindings.asStateFlow()

    @JvmStatic
    private external fun nativeScan(context: Context): Array<String>

    @JvmStatic
    private external fun nativeApplyActivitySecurity(activity: Activity): Array<String>

    @JvmStatic
    private external fun nativeRefreshCapturePolicy(context: Context): Array<String>

    @Synchronized
    fun start(context: Context) {
        if (appContext != null) return
        val application = context.applicationContext
        appContext = application
        if (BuildConfig.SECURITY_DETECT_CAPTURE || BuildConfig.SECURITY_BLOCK_HTTP_PROXY) {
            runCatching {
                ContextCompat.registerReceiver(
                    application, proxyReceiver, IntentFilter(Proxy.PROXY_CHANGE_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }.onFailure { Log.w(TAG, "Could not observe proxy changes; requests still recheck", it) }
        }
    }

    suspend fun scanForOfficialSource(context: Context): List<String> = withContext(Dispatchers.IO) {
        synchronized(nativeLock) {
            val environmentCodes = performScan(context.applicationContext)
            val captureFindings = if (BuildConfig.SECURITY_DETECT_CAPTURE || BuildConfig.SECURITY_BLOCK_HTTP_PROXY) {
                refreshCapturePolicyNow(context.applicationContext)
            } else {
                emptySet()
            }
            replaceScanCodes(environmentCodes + captureFindings)
            (environmentCodes + captureFindings).sorted()
        }
    }

    private fun performScan(context: Context): Set<String> {
        return if (!nativeLibraryLoaded) {
            setOf("native_library_unavailable")
        } else {
            runCatching { nativeScan(context.applicationContext).toSet() }
                .onFailure { Log.e(TAG, "Native security scan failed", it) }
                .getOrElse { setOf("native_scan_error") }
        }
    }

    /** Keep proxy policy current while allowing requests to continue after a risk finding. */
    fun checkNetworkRequest() {
        if (!BuildConfig.SECURITY_BLOCK_HTTP_PROXY) return
        val context = appContext ?: return
        if (!nativeLibraryLoaded) {
            publish(SecurityFinding("native_library_unavailable"))
            return
        }
        synchronized(nativeLock) {
            refreshCapturePolicyNow(context)
        }
    }

    fun applyActivitySecurity(activity: Activity) {
        if (!nativeLibraryLoaded) {
            NativeSecurityActions.blockScreenshots(activity)
            publish(SecurityFinding("native_library_unavailable"))
            return
        }
        val codes = runCatching { nativeApplyActivitySecurity(activity).toSet() }
            .onFailure { error -> Log.e(TAG, "Could not apply native activity security", error) }
            .getOrElse { setOf("screenshot_protection_unavailable") }
        codes.forEach { publish(SecurityFinding(it)) }
    }

    fun refreshCapturePolicy(context: Context) {
        if (!BuildConfig.SECURITY_DETECT_CAPTURE && !BuildConfig.SECURITY_BLOCK_HTTP_PROXY) return
        scope.launch {
            synchronized(nativeLock) { refreshCapturePolicyNow(context.applicationContext) }
        }
    }

    private fun refreshCapturePolicyNow(context: Context): Set<String> {
        val codes = if (!nativeLibraryLoaded) {
            setOf("capture_detection_unavailable")
        } else {
            runCatching { nativeRefreshCapturePolicy(context).toSet() }
                .onFailure { Log.e(TAG, "Could not refresh capture detection", it) }
                .getOrElse { setOf("capture_detection_unavailable") }
        }
        replaceScanCodes((scanCodes - captureCodes) + codes)
        return codes
    }

    fun recordNetworkFinding(code: String) {
        if (code !in setOf(
                "tls_validation_failed", "cleartext_traffic_blocked",
                "http_proxy_route_blocked", "https_downgrade_blocked"
            )) return
        publish(SecurityFinding(code))
    }

    private fun replaceScanCodes(codes: Set<String>) {
        synchronized(stateLock) {
            (codes - scanCodes).forEach { Log.w(TAG, "Security detection: " + it) }
            scanCodes = codes
            mutableFindings.value = (scanCodes + eventCodes).map(::SecurityFinding)
        }
    }

    private fun publish(finding: SecurityFinding) {
        synchronized(stateLock) {
            if (!eventCodes.add(finding.code)) return
            mutableFindings.value = (scanCodes + eventCodes).map(::SecurityFinding)
            Log.w(TAG, "Security detection: " + finding.code)
        }
    }
}
