package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.core.engine.singbox.SingBoxBackend

internal object CoreBackends {
    val registry = CoreRegistry(listOf(SingBoxBackend()))
}
