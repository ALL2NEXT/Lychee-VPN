package io.github.all2next.vpn.modules.security.api

import io.github.all2next.vpn.core.platform.security.SecurityFindingSink
import io.github.all2next.vpn.modules.security.application.SecurityFindingReporter

/** The Application owns one reporter for the native detector's findings. */
internal fun createSecurityFindingSink(): SecurityFindingSink = SecurityFindingReporter()
