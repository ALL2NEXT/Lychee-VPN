package io.github.all2next.vpn.core.platform.security

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.annotation.Keep
import io.github.all2next.vpn.BuildConfig
import io.github.all2next.vpn.core.network.security.SecurityProxySelector

/** Stable JNI entry points for Android screenshot and proxy protection. */
@Keep
object NativeSecurityActions {
    @JvmStatic
    fun blockScreenshots(activity: Activity) {
        if (!BuildConfig.SECURITY_BLOCK_SCREENSHOTS) return
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @JvmStatic
    fun setHttpProxyBlocking(enabled: Boolean) {
        if (!BuildConfig.SECURITY_BLOCK_HTTP_PROXY) return
        SecurityProxySelector.setCaptureProxyBlocked(enabled)
    }

    @JvmStatic
    fun reportFindings(context: Context, codes: Array<String>): Boolean =
        (context.applicationContext as? SecurityFindingSink)?.reportFindings(context, codes) ?: false

    @JvmStatic
    fun flushPendingFindings(context: Context) {
        (context.applicationContext as? SecurityFindingSink)?.flushPendingFindings(context)
    }
}
