package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.engine.singbox.SingBoxBackend
import io.github.all2next.vpn.core.engine.xray.XrayBackend

internal object CoreBackends {
    val registry = CoreRegistry(listOf(SingBoxBackend(), XrayBackend()))
}
