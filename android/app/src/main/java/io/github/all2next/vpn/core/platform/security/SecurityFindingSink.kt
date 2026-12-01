package io.github.all2next.vpn.core.platform.security

import android.content.Context

/** Host callback for the native detector's findings and lifecycle-triggered uploads. */
internal interface SecurityFindingSink {
    fun reportFindings(context: Context, codes: Array<String>): Boolean
    fun flushPendingFindings(context: Context)
}
