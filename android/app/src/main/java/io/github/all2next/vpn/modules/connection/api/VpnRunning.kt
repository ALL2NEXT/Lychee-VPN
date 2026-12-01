package io.github.all2next.vpn.modules.connection.api

import io.github.all2next.vpn.modules.connection.session.BoxVpnService

internal fun isVpnRunning(): Boolean = BoxVpnService.isRunning
