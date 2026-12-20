package io.github.all2next.vpn.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.all2next.vpn.app.composition.ClientViewModel
import io.github.all2next.vpn.app.navigation.AppNavigation
import io.github.all2next.vpn.core.platform.configuration.AppConfig
import io.github.all2next.vpn.core.platform.security.NativeSecurityDetector
import io.github.all2next.vpn.modules.connection.api.ConnectionProblem
import io.github.all2next.vpn.shared.model.VpnState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val client: ClientViewModel by viewModels()
    private val openHome = mutableStateOf(false)
    private var launchedVpnPermission: Long? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val id = launchedVpnPermission
        launchedVpnPermission = null
        if (id != null) {
            val problem = ConnectionProblem.PERMISSION_DENIED.takeIf { result.resultCode != Activity.RESULT_OK }
            client.connection.resolveVpnPermission(id, problem)
        }
        requestPendingVpnPermission()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeSecurityDetector.applyActivitySecurity(this)
        AppConfig.initialize(this)
        configureEdgeToEdge()

        launchedVpnPermission = savedInstanceState?.takeIf { it.containsKey(VPN_PERMISSION_REQUEST) }
            ?.getLong(VPN_PERMISSION_REQUEST)
        openHome.value = savedInstanceState == null && intent.action == ACTION_SHOW_VPN
        setContent { AppNavigation(this, client, openHome.value) { openHome.value = false } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                client.connection.refreshOriginalIp()
                launch { client.connection.permissionRequest.collect { requestPendingVpnPermission() } }
                launch { client.connection.vpnState.collect { if (it == VpnState.CONNECTED) offerNotifications() } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_SHOW_VPN) openHome.value = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        launchedVpnPermission?.let { outState.putLong(VPN_PERMISSION_REQUEST, it) }
    }

    private fun requestPendingVpnPermission() {
        if (launchedVpnPermission != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val id = client.connection.permissionRequest.value ?: return
        try {
            val intent = VpnService.prepare(this)
            if (intent == null) {
                client.connection.resolveVpnPermission(id, null)
            } else {
                launchedVpnPermission = id
                vpnPermissionLauncher.launch(intent)
            }
        } catch (error: RuntimeException) {
            launchedVpnPermission = null
            Log.w("MainActivity", "VPN permission unavailable (${error.javaClass.simpleName})")
            client.connection.resolveVpnPermission(id, ConnectionProblem.VPN_INIT_FAILED)
        }
    }

    private fun offerNotifications() {
        if (client.connection.vpnState.value != VpnState.CONNECTED ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) return
        val preferences = getPreferences(MODE_PRIVATE)
        if (preferences.getBoolean(NOTIFICATION_PERMISSION_OFFERED, false)) return
        preferences.edit().putBoolean(NOTIFICATION_PERMISSION_OFFERED, true).apply()
        try {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (error: RuntimeException) {
            Log.w("MainActivity", "Notification permission unavailable (${error.javaClass.simpleName})")
        }
    }

    private fun configureEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val isDarkTheme = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        insetsController.isAppearanceLightStatusBars = !isDarkTheme
        insetsController.isAppearanceLightNavigationBars = !isDarkTheme
    }

    companion object {
        internal const val ACTION_SHOW_VPN = "io.github.all2next.vpn.SHOW_VPN"
        private const val VPN_PERMISSION_REQUEST = "vpnPermissionRequest"
        private const val NOTIFICATION_PERMISSION_OFFERED = "notificationPermissionOffered"
    }
}
